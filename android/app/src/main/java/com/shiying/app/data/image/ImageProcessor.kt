package com.shiying.app.data.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 把网络图片变成能直接喂给视觉模型的东西。
 *
 * 为什么不把 CDN 地址直接传给模型？
 * 1. 服务商不一定愿意去拉我们的外链；
 * 2. 小红书 CDN 有防盗链，第三方服务器直接抓大概率 403；
 * 3. 原图动辄 3~8MB，base64 后还会再涨 33%，直接超过多数接口的请求体上限。
 *
 * 所以统一在本地做「下载 → 限长边缩放 → JPEG 压到 0.9 → base64」这一套，
 * 和 PC 端 `MAX_IMAGE_EDGE=2048 / JPEG_QUALITY=0.9` 保持一致——
 * 同样的参数跑出来的提示词，才跟桌面端对得上。
 *
 * 注意：这一步只在内存里完成，不落盘。选中的图用一次就丢。
 */
class ImageProcessor(
    private val client: OkHttpClient,
    private val logger: Logger,
) {

    /**
     * 取原图字节，直接喂给生图接口。
     *
     * PC 端是 Blob 原样直传（不压缩），这里也尽量保持——生图的画质上限由输入决定。
     * 但设了一个 6MB 的闸：超过就重压一次。理由是超大原图（8K 长图）会让
     * multipart 请求体膨胀到服务商直接 413，而多压一次肉眼几乎无差。
     */
    suspend fun fetchForAi(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val bytes = runCatching { download(url) }.getOrNull() ?: return@withContext null
        if (bytes.size <= MAX_UPLOAD_BYTES) return@withContext bytes

        val bitmap = runCatching { decodeScaled(bytes, MAX_EDGE) }.getOrNull() ?: return@withContext bytes
        val recompressed = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        bitmap.recycle()
        logger.info(
            LogStage.IMAGE, "原图过大，已重压",
            "from" to "${bytes.size / 1024}KB",
            "to" to "${recompressed.size / 1024}KB",
        )
        recompressed
    }

    suspend fun toDataUrl(url: String): String = withContext(Dispatchers.IO) {
        val bytes = download(url)
        val bitmap = decodeScaled(bytes, MAX_EDGE)
        val compressed = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        bitmap.recycle()

        logger.debug(
            LogStage.IMAGE, "图片转 dataUrl",
            "raw" to "${bytes.size / 1024}KB",
            "jpeg" to "${compressed.size / 1024}KB",
        )

        "data:image/jpeg;base64," + Base64.encodeToString(compressed, Base64.NO_WRAP)
    }

    private fun download(url: String): ByteArray {
        val request = Request.Builder()
            .url(url)
            // 小红书 CDN 会看 Referer，带上网页版来源比裸请求稳。
            .header("Referer", "https://www.xiaohongshu.com/")
            .header("User-Agent", BROWSER_UA)
            .build()

        val started = System.currentTimeMillis()
        val response = runCatching { client.newCall(request).execute() }.getOrElse {
            throw ImageFetchException("图片下载失败：${it.message}")
        }

        response.use { resp ->
            if (!resp.isSuccessful) {
                throw ImageFetchException("图片下载失败：HTTP ${resp.code}")
            }
            val bytes = resp.body.bytes()
            logger.info(
                LogStage.IMAGE, "图片下载完成",
                "code" to resp.code,
                "size" to "${bytes.size / 1024}KB",
                "cost" to "${System.currentTimeMillis() - started}ms",
            )
            return bytes
        }
    }

    /**
     * 两段式解码：先只读尺寸算采样率，再真正解码。
     * 直接解一张 4000px 的原图，低端机会直接 OOM。
     */
    private fun decodeScaled(bytes: ByteArray, maxEdge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) throw ImageFetchException("图片解码失败")

        var sample = 1
        while (longest / (sample * 2) >= maxEdge) {
            sample *= 2
        }

        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: throw ImageFetchException("图片解码失败")

        val currentLongest = max(decoded.width, decoded.height)
        if (currentLongest <= maxEdge) return decoded

        val scale = maxEdge.toFloat() / currentLongest
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private companion object {
        const val MAX_EDGE = 2048
        const val JPEG_QUALITY = 90
        const val MAX_UPLOAD_BYTES = 6 * 1024 * 1024
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/141.0.0.0 Mobile Safari/537.36"
    }
}

class ImageFetchException(message: String) : Exception(message)
