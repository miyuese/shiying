package com.shiying.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 配图输出尺寸的算法测试。
 *
 * 这段逻辑看着只是算术，但它决定了两件用户能直接看见的事：
 * 1. 出来的是不是底图那个比例（横图被掰成竖图是旧版最刺眼的问题）
 * 2. 单张有多少像素（旧的四宫格切完每格 512×512，这就是"画质低"的根子）
 */
class ConstantsTest {

    @Test
    fun `竖图按底图比例换算，长边固定 1536`() {
        // 1080×1440 = 3:4 → 1152×1536
        assertEquals("1152x1536", Constants.sizeForSource(1080, 1440))
        // 1080×1920 = 9:16 → 864×1536
        assertEquals("864x1536", Constants.sizeForSource(1080, 1920))
    }

    @Test
    fun `横图不再被掰成竖图`() {
        assertEquals("1536x864", Constants.sizeForSource(1920, 1080))
    }

    @Test
    fun `方图两边一样长`() {
        assertEquals("1536x1536", Constants.sizeForSource(1000, 1000))
    }

    @Test
    fun `极端长条的短边有下限`() {
        // 100×2000 等比算出来 76.8，直接出会窄成一条，必须夹到下限
        assertEquals("512x1536", Constants.sizeForSource(100, 2000))
    }

    @Test
    fun `尺寸读数失败时给兜底竖图`() {
        assertEquals("1024x1536", Constants.sizeForSource(0, 0))
        assertEquals("1024x1536", Constants.sizeForSource(-1, 100))
    }

    @Test
    fun `官方档回退按比例三选一`() {
        assertEquals("1024x1536", Constants.officialSizeFor(1080, 1440))
        assertEquals("1024x1024", Constants.officialSizeFor(1000, 1000))
        assertEquals("1536x1024", Constants.officialSizeFor(1920, 1080))
    }
}
