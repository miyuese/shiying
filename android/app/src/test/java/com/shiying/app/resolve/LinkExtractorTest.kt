package com.shiying.app.resolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 链接抽取的单元测试。
 *
 * 这块看着简单，实际上是最容易出错的地方——真实的分享文本长这样：
 *   「38 个显瘦穿搭公式 http://xhslink.com/a/AbCdEf，复制本条信息，打开【小红书】App查看精彩内容！」
 * 链接后面紧跟着中文逗号和括号，正则边界切不干净就会把标点带进 URL。
 */
class LinkExtractorTest {

    @Test
    fun `小红书分享文本里带中文标点也能切干净`() {
        val text = "38 个显瘦穿搭公式 http://xhslink.com/a/AbCdEf，复制本条信息，打开【小红书】App查看精彩内容！"
        val link = LinkExtractor.extract(text)

        assertEquals(Platform.XIAOHONGSHU, link?.platform)
        assertEquals("http://xhslink.com/a/AbCdEf", link?.url)
    }

    @Test
    fun `xsec_token 必须完整保留，丢了就是 404`() {
        val text = "https://www.xiaohongshu.com/discovery/item/60f7e4ca00000000210370eb" +
            "?source=webshare&xsec_token=ABMAsqNV55BoidmFGHJv09lgX4JpHG_TAD-QbfUtop5Us=&xsec_source=pc_share"
        val url = LinkExtractor.extract(text)?.url

        assertTrue(url!!.contains("xsec_token=ABMAsqNV55BoidmFGHJv09lgX4JpHG_TAD-QbfUtop5Us="))
    }

    @Test
    fun `rednote 国际域名同样认得出来`() {
        val text = "https://www.rednote.com/explore/6915bf1300000000070380e4?xsec_token=ABxxxx"
        val link = LinkExtractor.extract(text)

        assertEquals(Platform.XIAOHONGSHU, link?.platform)
    }

    @Test
    fun `Instagram 帖子链接`() {
        val link = LinkExtractor.extract("Check this out https://www.instagram.com/p/C2bXvXPLpQe/")
        assertEquals(Platform.INSTAGRAM, link?.platform)
        assertEquals("https://www.instagram.com/p/C2bXvXPLpQe", link?.url)
    }

    @Test
    fun `Instagram reel 链接`() {
        val link = LinkExtractor.extract("https://instagram.com/reel/AbCdEf12345")
        assertEquals(Platform.INSTAGRAM, link?.platform)
    }

    @Test
    fun `没有链接时返回 null`() {
        assertNull(LinkExtractor.extract("今天天气不错，随便说点什么"))
        assertNull(LinkExtractor.extract(""))
        assertNull(LinkExtractor.extract("   "))
    }
}
