package com.shiying.app.data.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.shiying.app.core.Constants
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 图片文件仓库。
 *
 * 为什么用文件而不是数据库 blob：
 * 原图动辄 2~8MB，塞进 SQLite 会让库文件膨胀、备份变慢，还没法直接用 Coil 的文件加载器。
 * 元数据（人物卡、相册、任务）走 JSON，图片本体走 `filesDir/images/`，两边只靠文件名关联。
 *
 * 存的是**相对文件名**而不是绝对路径——`filesDir` 在极少数情况下会变，
 * 存绝对路径会导致升级后所有图片"凭空消失"。
 */
class ImageStore(
    private val context: Context,
    private val client: OkHttpClient,
    private val logger: Logger,
) {

    private val root: File
        get() = File(context.filesDir, DIR).apply { if (!exists()) mkdirs() }

    private val seq = AtomicLong(0)

    /** 生成一个不会撞车的文件名。前缀用于区分来源，便于日后按业务清理。 */
    fun newName(prefix: String, ext: String = "jpg"): String =
        "${prefix}_${System.currentTimeMillis()}_${seq.incrementAndGet()}.$ext"

    fun saveBytes(bytes: ByteArray, name: String): String {
        val target = File(root, name)
        target.writeBytes(bytes)
        return name
    }

    /**
     * 存 Bitmap。`maxEdge > 0` 时先等比缩到该长边——
     * 用于人物卡源图这类不需要全尺寸的场景，省空间也省后续上传时间。
     */
    fun saveBitmap(bitmap: Bitmap, name: String, maxEdge: Int = 0, quality: Int = Constants.IMAGE_JPEG_QUALITY): String {
        val scaled = if (maxEdge > 0) scaleTo(bitmap, maxEdge) else bitmap
        val bytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
        if (scaled !== bitmap) scaled.recycle()
        return saveBytes(bytes, name)
    }

    /** 下载网络图片并原样落盘（不压缩，保原画质）。 */
    suspend fun download(url: String, name: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            // 小红书 CDN 会看 Referer，带上网页版来源比裸请求稳。
            .header("Referer", "https://www.xiaohongshu.com/")
            .header("User-Agent", BROWSER_UA)
            .build()

        val started = System.currentTimeMillis()
        runCatching {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    logger.warn(LogStage.STORE, "下载图片失败", "code" to resp.code, "url" to url.take(80))
                    return@withContext null
                }
                val bytes = resp.body.bytes()
                val saved = saveBytes(bytes, name)
                logger.info(
                    LogStage.STORE, "图片已保存",
                    "size" to "${bytes.size / 1024}KB",
                    "cost" to "${System.currentTimeMillis() - started}ms",
                )
                saved
            }
        }.getOrElse {
            logger.warn(LogStage.STORE, "下载图片异常", "url" to url.take(80), "err" to (it.message ?: "-"))
            null
        }
    }

    fun file(name: String): File? = File(root, name).takeIf { it.exists() }

    fun read(name: String): ByteArray? = file(name)?.readBytes()

    fun exists(name: String): Boolean = File(root, name).exists()

    fun dataUrl(name: String): String? {
        val bytes = read(name) ?: return null
        return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /**
     * 本地图 → dataUrl，先按长边缩放再压 JPEG。
     *
     * 相册里的成品可能是 2K/4K，直接 base64 会变成十几 MB，视觉模型接口会拒收；
     * 反推要的是"看得清"，不是原画质，所以这里统一缩到 [Constants.MAX_IMAGE_EDGE]。
     */
    suspend fun dataUrlScaled(name: String, maxEdge: Int = Constants.MAX_IMAGE_EDGE): String? =
        withContext(Dispatchers.IO) {
            val bitmap = decode(name, maxEdge) ?: return@withContext null
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, Constants.IMAGE_JPEG_QUALITY, out)
            bitmap.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }

    /** 解码成 Bitmap（按长边采样，避免一张 4000px 原图直接 OOM）。 */
    fun decode(name: String, maxEdge: Int = Constants.MAX_IMAGE_EDGE): Bitmap? {
        val bytes = read(name) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null

        var sample = 1
        while (longest / (sample * 2) >= maxEdge) sample *= 2

        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null

        return if (max(decoded.width, decoded.height) <= maxEdge) decoded else scaleTo(decoded, maxEdge)
    }

    fun delete(name: String) {
        if (name.isBlank()) return
        runCatching { File(root, name).delete() }
    }

    fun deleteAll(names: Collection<String>) {
        names.forEach { delete(it) }
    }

    /**
     * 按文件名前缀清一批，返回实际删掉的数量。
     *
     * 给「没有归属的临时文件」用（比如临时参考脸）——它们不在任何 store 的索引里，
     * 只能靠命名约定回收。按前缀删比"记一张清单"更稳：即便某次写入后进程被杀，
     * 残留文件也会在下次启动被扫到。
     */
    fun deleteByPrefix(prefix: String): Int {
        if (prefix.isBlank()) return 0
        val targets = root.listFiles()?.filter { it.name.startsWith(prefix) }.orEmpty()
        return targets.count { runCatching { it.delete() }.getOrDefault(false) }
    }

    /** 统计已占用空间，设置页展示用。 */
    fun usedBytes(): Long = root.listFiles()?.sumOf { it.length() } ?: 0L

    private fun scaleTo(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        ).also { if (it !== bitmap) bitmap.recycle() }
    }

    private companion object {
        const val DIR = "images"
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/141.0.0.0 Mobile Safari/537.36"
    }
}
