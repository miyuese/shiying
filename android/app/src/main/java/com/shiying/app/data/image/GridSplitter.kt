package com.shiying.app.data.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * 拼图切分。
 *
 * 拍一套走的是「一次请求出一张拼图，再由客户端切成多张」，所以切分是产品功能的一部分，
 * 不是纯工具代码。宽高同时除以列数/行数，比例天然不变——
 * 3:4 的图切 2×2，每格还是 3:4，不需要额外裁切（这正是「保留原比例」能成立的原因）。
 */
object GridSplitter {

    /** 按张数决定排布：1 张不切、2 张左右切、其余按 2×2。 */
    fun split(bytes: ByteArray, count: Int): List<ByteArray> = when {
        count <= 1 -> listOf(bytes)
        count == 2 -> split(bytes, 2, 1)
        else -> split(bytes, 2, 2)
    }

    fun split(bytes: ByteArray, cols: Int, rows: Int): List<ByteArray> {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return listOf(bytes)
        val cw = max(1, bitmap.width / cols)
        val ch = max(1, bitmap.height / rows)

        val out = mutableListOf<ByteArray>()
        // 行优先：先第一排从左到右，和用户看到的顺序一致
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x = c * cw
                val y = r * ch
                // 最后一列/行吃掉除不尽的余数，避免边缘几像素留白或丢失
                val w = if (c == cols - 1) bitmap.width - x else cw
                val h = if (r == rows - 1) bitmap.height - y else ch
                if (w <= 0 || h <= 0) continue

                val cell = Bitmap.createBitmap(bitmap, x, y, w, h)
                val buffer = ByteArrayOutputStream().use { stream ->
                    cell.compress(Bitmap.CompressFormat.JPEG, 95, stream)
                    stream.toByteArray()
                }
                if (cell !== bitmap) cell.recycle()
                out += buffer
            }
        }
        bitmap.recycle()
        return out.ifEmpty { listOf(bytes) }
    }
}
