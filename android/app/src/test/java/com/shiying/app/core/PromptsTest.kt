package com.shiying.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 提示词里「图几是场景、图几是脸」的约定测试。
 *
 * 这些断言看着琐碎，但它们锁的是一个踩过坑的硬约定：图序说反了，
 * 模型会把场景脸换到人物身上，出图全废还不报错（PC 端为此留下过注释）。
 *
 * 临时参考脸（单张照片）走 [Prompts.multiImagePrefix] 的 `faceCount == 1` 分支，
 * 文案必须是「两张参考图」，不能是「第二张及之后均为同一个人」——
 * 后者是给多图参考写的，套到单张上会让模型去找不存在的第三张。
 */
class PromptsTest {

    @Test
    fun `单张人脸参考按两张图描述`() {
        val prefix = Prompts.multiImagePrefix(sourceCount = 1, faceCount = 1)
        assertNotNull(prefix)
        assertTrue("应说明是两张参考图", prefix!!.contains("两张参考图"))
        assertFalse("单张不应套用多图措辞", prefix.contains("第二张及之后"))
        assertTrue("必须点明第二张是面部身份", prefix.contains("面部身份"))
    }

    @Test
    fun `多张人脸参考按同一人描述`() {
        val prefix = Prompts.multiImagePrefix(sourceCount = 1, faceCount = 3)
        assertNotNull(prefix)
        assertTrue(prefix!!.contains("4 张参考图"))
        assertTrue(prefix.contains("第二张及之后"))
        assertTrue("多张要说明是同一人", prefix.contains("同一个人"))
    }

    @Test
    fun `没有人脸参考时不给图序说明`() {
        assertNull(Prompts.multiImagePrefix(sourceCount = 1, faceCount = 0))
    }

    @Test
    fun `换脸模板始终把图1定为场景基准`() {
        val template = Prompts.faceswap()
        assertTrue("必须点明图1是唯一基础图", template.contains("图1"))
        // 换脸模板自足，不接受外部提示词；这条断言防的是"某天有人又给它加参数"
        assertFalse("不应残留空的占位换行", template.startsWith("\n"))
    }

    @Test
    fun `重绘说明明确接受直接上传的照片`() {
        // 临时参考脸能不能用，提示词层面就靠这一句兜底
        assertTrue(Prompts.REDRAW_GUIDE.contains("直接上传的照片"))
    }
}
