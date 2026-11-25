package com.shiying.app.resolve

import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 小红书图文笔记解析。
 *
 * 原理：网页版笔记页在未登录状态下也会吐出完整 HTML，
 * 里面嵌着 `window.__INITIAL_STATE__`，笔记的所有图片地址就在这个 JSON 里。
 *
 * 关键点：
 * 1. UA 必须带 `xiaohongshu` 字样，否则拿到的是空壳页。
 * 2. 分享链接里的 `xsec_token` 不能丢，丢了服务端直接 404。
 *
 * 不需要 Cookie、不需要 x-s/x-t 签名——那套是移动端 API 的门槛，走网页端绕开了。
 *
 * 这个类只管"把页面拿回来"，结构和字段的差异全交给 [XhsStateParser]。
 */
class XhsResolver(
    private val client: OkHttpClient,
    private val logger: Logger,
) {

    suspend fun resolve(link: ExtractedLink): ResolvedPost = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()

        val (html, finalUrl) = followAndFetch(link.url)
        val urlNoteId = extractNoteId(finalUrl) ?: extractNoteId(link.url)

        logger.debug(
            LogStage.PARSE, "开始解析笔记",
            "noteId" to (urlNoteId ?: "-"),
            "html" to "${html.length / 1024}KB",
        )

        val stateText = extractInitialState(html)
            ?: throw ResolveFailure.RequiresWebView("页面里没有 __INITIAL_STATE__，可能需要登录态")

        val parsed = XhsStateParser.parse(stateText, urlNoteId)

        logger.info(
            LogStage.PARSE, "笔记结构命中",
            "structure" to parsed.structure,
            "images" to parsed.images.size,
        )

        ResolvedPost(
            platform = Platform.XIAOHONGSHU,
            postId = parsed.noteId ?: urlNoteId ?: "unknown",
            sourceUrl = finalUrl,
            title = parsed.title,
            author = parsed.author,
            images = parsed.images,
        ).also {
            logger.info(
                LogStage.RESOLVE, "小红书解析完成",
                "images" to it.images.size,
                "author" to (it.author ?: "-"),
                "cost" to "${System.currentTimeMillis() - started}ms",
            )
        }
    }

    /** 短链（xhslink）要跟一次 302 才拿得到真实笔记地址；直接链接则一把 GET 搞定。 */
    private fun followAndFetch(url: String): Pair<String, String> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .build()

        val started = System.currentTimeMillis()
        val response = runCatching { client.newCall(request).execute() }.getOrElse {
            throw ResolveFailure.Network("请求笔记页失败：${it.message}")
        }

        response.use { resp ->
            val finalUrl = resp.request.url.toString()
            logger.info(
                LogStage.NET, "GET 笔记页",
                "code" to resp.code,
                "final" to finalUrl.take(120),
                "cost" to "${System.currentTimeMillis() - started}ms",
            )
            if (!resp.isSuccessful) {
                throw when (resp.code) {
                    404 -> ResolveFailure.PostUnavailable("笔记不存在或链接已失效（404）")
                    403 -> ResolveFailure.RequiresWebView("被拒绝访问（403），建议改用内置浏览器")
                    else -> ResolveFailure.Network("HTTP ${resp.code}")
                }
            }
            return resp.body.string() to finalUrl
        }
    }

    private fun extractNoteId(url: String): String? {
        return Regex("""/(?:explore|discovery/item)/([0-9a-fA-F]{16,32})""").find(url)?.groupValues?.get(1)
    }

    /**
     * 抠出 __INITIAL_STATE__ 的 JSON 文本。
     * 小红书这个变量后面不一定紧跟 </script>，所以从赋值处截到最近的 </script> 更稳。
     */
    private fun extractInitialState(html: String): String? {
        val marker = html.indexOf("__INITIAL_STATE__")
        if (marker < 0) return null
        val eq = html.indexOf('=', marker)
        if (eq < 0) return null
        val end = html.indexOf("</script>", eq)
        if (end < 0) return null
        return html.substring(eq + 1, end).trim().trimEnd(';')
    }

    private companion object {
        /** 这个尾巴上的 "xiaohongshu" 就是通行证，删了会拿到空壳页。 */
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/141.0.0.0 Mobile Safari/537.36 xiaohongshu"
    }
}
