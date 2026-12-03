package com.shiying.app.resolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 小红书 state 解析的离线测试。
 *
 * 样本结构全部来自 2026-11-21 抓到的真实页面（字段和层级原样保留，只删了无关内容）。
 * 平台改版时可以拿新页面直接替换样本，比每次真连小红书快得多。
 */
class XhsStateParserTest {

    // ------------------------------------------------------------ 新版结构（rednote.com）

    private val modernImage = """
        {
          "infoList": [
            {
              "imageScene": "H5_DTL",
              "url": "http://sns-web-i10.rednotecdn.com/202611212212/cece3f02/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8!rnh5jpg"
            },
            {
              "imageScene": "H5_PRV",
              "url": "http://sns-web-i10.rednotecdn.com/c8cced7a/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8?imageView2/2/w/240/format/jpg/q/50"
            }
          ],
          "livePhoto": false,
          "stream": {},
          "fileId": "1040g2sg327r1i7fpng705on4r4lnood7ng07ps8",
          "height": 5120,
          "width": 3872,
          "url": "http://sns-web-i10.rednotecdn.com/202611212212/cece3f02/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8!rnh5jpg",
          "traceId": ""
        }
    """.trimIndent()

    private fun modernState(images: String): String = """
        {
          "global": { "appSettings": { "fakeModalPercent": 0.02 } },
          "noteData": {
            "data": {
              "noteData": {
                "noteId": "6b0162fd000000002b03f590",
                "title": "顶帅双子星",
                "desc": "#188[话题]#",
                "type": "normal",
                "user": { "nickName": "Xy.", "userId": "62e4d92b" },
                "imageList": [ $images ]
              }
            }
          }
        }
    """.trimIndent()

    @Test
    fun `新版结构能解析出笔记和图片`() {
        val parsed = XhsStateParser.parse(modernState(modernImage), "6b0162fd000000002b03f590")

        assertEquals("noteData.data.noteData", parsed.structure)
        assertEquals("6b0162fd000000002b03f590", parsed.noteId)
        assertEquals("顶帅双子星", parsed.title)
        assertEquals("Xy.", parsed.author)
        assertEquals(1, parsed.images.size)
    }

    @Test
    fun `新版预览直接用无水印源图，不碰带水印的展示地址`() {
        val image = XhsStateParser.parse(modernState(modernImage), null).images.single()

        // 平台展示地址带 `!rnh5jpg` 处理规格，服务端会叠「小红书」水印；预览必须绕开它。
        assertEquals(
            "https://sns-img-bd.xhscdn.com/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8",
            image.displayUrl,
        )
        assertEquals(image.originalUrl, image.displayUrl)
    }

    @Test
    fun `新版用 fileId 直接拼原图，不依赖地址里的 token`() {
        val image = XhsStateParser.parse(modernState(modernImage), null).images.single()

        assertEquals(
            listOf(
                "https://sns-img-bd.xhscdn.com/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8",
                "https://ci.xiaohongshu.com/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8",
                "https://sns-img-hw.xhscdn.com/1040g2sg327r1i7fpng705on4r4lnood7ng07ps8",
            ),
            image.originalCandidates,
        )
        assertEquals(3872, image.width)
        assertEquals(5120, image.height)
    }

    @Test
    fun `新版多图全部解析`() {
        val two = modernImage + "," + modernImage.replace("1040g2sg327r1i7fpng705on4r4lnood7ng07ps8", "1040g2sgOTHER")
        val parsed = XhsStateParser.parse(modernState(two), null)

        assertEquals(2, parsed.images.size)
        assertTrue(parsed.images[1].originalCandidates.first().endsWith("1040g2sgOTHER"))
    }

    // ------------------------------------------------------------ 旧版结构（xiaohongshu.com）

    private val legacyState = """
        {
          "note": {
            "noteDetailMap": {
              "60f7e4ca00000000210370eb": {
                "note": {
                  "noteId": "60f7e4ca00000000210370eb",
                  "title": "旧版笔记",
                  "user": { "nickname": "老王" },
                  "imageList": [
                    {
                      "urlDefault": "https://sns-webpic-qc.xhscdn.com/202511292028/abc/1040g00830t2hgqelk4005o49b2u097vri7c1ij8!nd_dft_wlteh_webp_3",
                      "urlPre": "https://sns-webpic-qc.xhscdn.com/202511292028/def/1040g00830t2hgqelk4005o49b2u097vri7c1ij8!nd_prv_wlteh_webp_3",
                      "width": 1080,
                      "height": 1440
                    }
                  ]
                }
              }
            }
          }
        }
    """.trimIndent()

    @Test
    fun `旧版结构仍然能用`() {
        val parsed = XhsStateParser.parse(legacyState, "60f7e4ca00000000210370eb")

        assertEquals("noteDetailMap", parsed.structure)
        assertEquals("旧版笔记", parsed.title)
        assertEquals("老王", parsed.author)
        assertEquals(1, parsed.images.size)
        // 旧结构没有 fileId，token 从 urlDefault 里抠（要切掉 ! 和 ? 之后的部分）
        assertEquals(
            "https://sns-img-bd.xhscdn.com/1040g00830t2hgqelk4005o49b2u097vri7c1ij8",
            parsed.images.single().originalCandidates.first(),
        )
        // 预览同样切到源图，否则旧结构的图一进预览就带水印
        assertEquals(
            "https://sns-img-bd.xhscdn.com/1040g00830t2hgqelk4005o49b2u097vri7c1ij8",
            parsed.images.single().displayUrl,
        )
    }

    @Test
    fun `拿不到源图文件名时预览退回平台展示地址`() {
        // livePhoto、极老分享图是另一套命名，拼源图域名只会 404，这时宁可带水印也不能白屏
        val state = """
            {
              "noteData": {
                "data": {
                  "noteData": {
                    "imageList": [
                      { "url": "https://sns-web-i10.rednotecdn.com/2026/9f8e/01e6c4049f66c596001000000001916db21a13_0.jpg!nc_n_webp_mw_1" }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val image = XhsStateParser.parse(state, null).images.single()
        assertEquals(
            "https://sns-web-i10.rednotecdn.com/2026/9f8e/01e6c4049f66c596001000000001916db21a13_0.jpg!nc_n_webp_mw_1",
            image.displayUrl,
        )
    }

    // ------------------------------------------------------------ JS 字面量与失败分类

    @Test
    fun `undefined 字面量不影响解析`() {
        val state = """
            {
              "noteData": {
                "data": {
                  "noteData": {
                    "title": "带 undefined 的",
                    "playLaunch": undefined,
                    "imageList": [ { "url": "https://cdn.example.com/1040gabc", "traceId": "" } ]
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = XhsStateParser.parse(state, null)
        assertEquals("带 undefined 的", parsed.title)
        assertEquals(1, parsed.images.size)
    }

    @Test
    fun `笔记数据是空对象时判定为不可用而不是结构变化`() {
        val state = """{ "noteData": { "data": { "noteData": {} } } }"""

        val error = runCatching { XhsStateParser.parse(state, null) }.exceptionOrNull()
        assertTrue("应当是 PostUnavailable，实际：$error", error is ResolveFailure.PostUnavailable)
    }

    @Test
    fun `平台返回非 200 错误码时判定为不可用`() {
        val state = """
            {
              "noteData": {
                "errorNoteData": { "routeQuery": { "code": "404" } }
              }
            }
        """.trimIndent()

        val error = runCatching { XhsStateParser.parse(state, null) }.exceptionOrNull()
        assertTrue("应当是 PostUnavailable，实际：$error", error is ResolveFailure.PostUnavailable)
    }

    @Test
    fun `完全没有笔记数据时判定为结构变化`() {
        val error = runCatching { XhsStateParser.parse("""{ "global": {} }""", null) }.exceptionOrNull()
        assertTrue("应当是 StructureChanged，实际：$error", error is ResolveFailure.StructureChanged)
    }

    @Test
    fun `imageList 为空列表时判定为结构变化`() {
        val state = """{ "noteData": { "data": { "noteData": { "imageList": [] } } } }"""

        val error = runCatching { XhsStateParser.parse(state, null) }.exceptionOrNull()
        assertTrue("应当是 StructureChanged，实际：$error", error is ResolveFailure.StructureChanged)
    }
}
