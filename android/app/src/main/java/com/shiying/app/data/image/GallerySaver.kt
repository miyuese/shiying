package com.shiying.app.data.image

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * 把图片写进系统相册。
 *
 * 「原画质下载」这件事在安卓上的落脚点就是这里：
 * 拿 CDN 原图字节原样写进 MediaStore，不重新编码、不缩放。
 * 相册路径固定在 `Pictures/拾影`，用户找得到，也不会和相机胶卷混在一起。
 */
class GallerySaver(
    private val context: Context,
    private val client: OkHttpClient,
    private val logger: Logger,
) {

    suspend fun downloadToGallery(urls: List<String>, baseName: String): Boolean = withContext(Dispatchers.IO) {
        val bytes = fetch(urls) ?: return@withContext false
        save(bytes, baseName)
    }

    /** 候选地址依次尝试——CDN 单节点 403 是常态，换一个就好。 */
    private suspend fun fetch(urls: List<String>): ByteArray? {
        for (url in urls) {
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://www.xiaohongshu.com/")
                .header("User-Agent", BROWSER_UA)
                .build()
            val bytes = runCatching {
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body.bytes()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                logger.info(LogStage.STORE, "原图已取回", "size" to "${bytes.size / 1024}KB")
                return bytes
            }
            logger.warn(LogStage.STORE, "原图候选失败", "url" to url.take(80))
        }
        return null
    }

    fun save(bytes: ByteArray, baseName: String): Boolean {
        val fileName = "$baseName.jpg"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = runCatching {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: return false

            val ok = runCatching {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } != null
            }.getOrDefault(false)

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            runCatching { resolver.update(uri, values, null, null) }
            if (ok) logger.info(LogStage.STORE, "已存入相册", "name" to fileName)
            return ok
        }

        // Android 9 及以下：直接写公共目录 + 通知媒体库扫描
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            ALBUM,
        ).apply { if (!exists()) mkdirs() }
        val file = File(dir, fileName)
        val ok = runCatching { file.writeBytes(bytes) }.isSuccess
        if (ok) {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
            logger.info(LogStage.STORE, "已存入相册", "name" to fileName)
        }
        return ok
    }

    private companion object {
        const val ALBUM = "拾影"
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/141.0.0.0 Mobile Safari/537.36"
    }
}
