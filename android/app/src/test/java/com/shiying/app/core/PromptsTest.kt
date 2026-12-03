package com.shiying.app.core

import org.junit.Assert.assertEquals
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

    // ------------------------------------------------------------ 配图

    @Test
    fun `配图一次只要求一张，不再拼宫格`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.BY_THE_WINDOW)
        assertTrue(template.contains("one single full-bleed photograph"))
        // 拼宫格是把 N 张塞进一张画布，切完每张只剩 1/N 的像素——画质低就是这么来的
        assertFalse("不应再有四宫格排布", template.contains("2x2"))
        assertFalse("不应再有并排排布", template.contains("side by side"))
    }

    @Test
    fun `配图不写死比例，跟着底图走`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.A_CORNER)
        assertTrue(template.contains("matching the aspect ratio of the reference image"))
        assertFalse("比例不再由模板决定", template.contains("3:4"))
    }

    @Test
    fun `配图不出现任何人体`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.HALF_WAY_THROUGH)
        assertTrue("必须硬禁一切人体形态", template.contains("nobody in this room, in any form"))
        assertTrue("点名禁止手", template.contains("no hand"))
        assertTrue("点名禁止背影", template.contains("no figure walking away"))
        assertFalse("不再有允许手进入的旧规定", template.contains("may enter from the edge"))
    }

    @Test
    fun `配图明确否定编辑语义`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.A_CORNER)
        // 这是"只变光影"的根因：/images/edits 默认就是改这张图，
        // 旧模板还写着 Keep its space, its objects，等于命令模型保留原图
        assertTrue("必须显式说明不是编辑", template.contains("This is not an edit"))
        assertTrue("必须禁止返回原图的变体", template.contains("Do not return a variation"))
        assertTrue("参考图只给生活底色，不给构图", template.contains("Do not copy its framing"))
        assertFalse("不能再要求保留原图物件", template.contains("Keep its space"))
    }

    @Test
    fun `配图要求新增原图没有的物件`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.JUST_CAME_BACK)
        assertTrue("新增物件是防止退化成调光的硬约束", template.contains("must not appear in the reference image"))
        assertTrue("机位必须换", template.contains("a different height, a different distance, a different direction"))
    }

    @Test
    fun `切面描述不含任何人体部位`() {
        val body = Regex(
            "\\b(hand|hands|arm|arms|wrist|shoulder|leg|legs|foot|feet|finger|fingers|palm|" +
                "face|person|people|someone|body|silhouette|head|walking away)\\b",
        )
        Prompts.SceneMood.entries.forEach { mood ->
            val hit = body.find(mood.brief.lowercase())
            assertNull("切面「${mood.label}」里还残留人体描述：${hit?.value}", hit)
        }
    }

    @Test
    fun `配图点名排除模型画不好的东西`() {
        val template = Prompts.suiteScene(Prompts.SceneMood.POCKET_DUMP)
        assertTrue("文字", template.contains("no text of any kind"))
        assertTrue("精细重复结构", template.contains("thin repetitive structures"))
        assertTrue("密集小物", template.contains("dense piles of small objects"))
        assertTrue("清晰镜面倒影", template.contains("no clear mirror image"))
        assertTrue("对称建筑", template.contains("no symmetric architecture"))
    }

    @Test
    fun `生活切面至少十种且彼此不重复`() {
        val moods = Prompts.SceneMood.entries
        assertTrue("至少要有 10 种，否则连出几次又是模板味", moods.size >= 10)
        assertEquals("每种切面的描述必须不同", moods.size, moods.map { it.brief }.distinct().size)
        assertEquals("标签也要唯一", moods.size, moods.map { it.label }.distinct().size)
    }

    @Test
    fun `一批挑出的切面互不重复`() {
        repeat(30) {
            val picked = Prompts.SceneMood.pickMany(3)
            assertEquals(3, picked.size)
            assertEquals("同一批里不能撞车", 3, picked.distinct().size)
        }
    }

    @Test
    fun `挑切面时避开上一批用过的`() {
        val exclude = listOf(Prompts.SceneMood.BY_THE_WINDOW, Prompts.SceneMood.A_CORNER)
        repeat(50) {
            val picked = Prompts.SceneMood.pickMany(3, exclude)
            assertTrue("不能撞上一批", picked.none { it in exclude })
        }
    }
}
