package com.shiying.app.resolve

import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Instagram 图文帖子解析。
 *
 * Instagram 的私有 API（`i.instagram.com/api/v1/...`）和 `?__a=1` 现在都不稳，
 * 要么要登录态，要么要伪造一整套 header。这里走一条更省事的侧门：
 *
 * **把 UA 伪装成 Googlebot，请求帖子页 `https://www.instagram.com/p/{shortcode}/`。**
 *
 * 因为 Instagram 必须让搜索引擎抓到公开内容，所以对爬虫 UA 它会返回一个内嵌完整 JSON
 * 的 HTML ——未登录也能拿到。JSON 里甚至有个 `if_not_gated_logged_out` 字段，
 * 专门就是给未登录视角准备的。
 *
 * 拿到 JSON 之后：shortcode 转成数字 media id → 定位 media 对象 →
 * 单图读 `image_versions2.candidates[]`，多图读 `carousel_media[]`，各取尺寸最大的一档。
 */
class IgResolver(
    private val client: OkHttpClient,
    private val logger: Logger,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun resolve(link: ExtractedLink): ResolvedPost = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val shortcode = extractShortcode(link.url)
            ?: throw ResolveFailure.InvalidInput()
        val mediaId = shortcodeToMediaId(shortcode)

        val html = fetchPostPage(shortcode)
        val media = findMedia(html, mediaId)
            ?: throw classifyFailure(html)

        val images = collectImages(media)
        if (images.isEmpty()) {
            throw ResolveFailure.StructureChanged("media 对象里没有可用图片（可能是纯视频帖）")
        }

        logger.info(
            LogStage.RESOLVE, "Instagram 解析完成",
            "images" to images.size,
            "cost" to "${System.currentTimeMillis() - started}ms",
        )

        ResolvedPost(
            platform = Platform.INSTAGRAM,
            postId = shortcode,
            sourceUrl = "https://www.instagram.com/p/$shortcode/",
            images = images,
        )
    }

    private fun fetchPostPage(shortcode: String): String {
        val request = Request.Builder()
            .url("https://www.instagram.com/p/$shortcode/")
            .header("User-Agent", GOOGLEBOT_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        val started = System.currentTimeMillis()
        val response = runCatching { client.newCall(request).execute() }.getOrElse {
            // 国内最常见的就是这一条：网络到不了 Instagram。
            throw ResolveFailure.Network(
                "连不上 Instagram，请确认手机的网络线路可用（${it.message}）"
            )
        }
        return response.use { resp ->
            logger.info(
                LogStage.NET, "GET 帖子页",
                "code" to resp.code,
                "cost" to "${System.currentTimeMillis() - started}ms",
            )
            if (!resp.isSuccessful) {
                throw ResolveFailure.Network("Instagram 返回 HTTP ${resp.code}")
            }
            resp.body.string()
        }
    }

    private fun extractShortcode(url: String): String? =
        Regex("""instagram\.com/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""")
            .find(url)?.groupValues?.get(1)

    /** shortcode 是 media id 的 64 进制表示（字母表顺序固定），逆推即可定位帖子。 */
    private fun shortcodeToMediaId(shortcode: String): String {
        var id = 0L
        for (ch in shortcode) {
            val digit = ALPHABET.indexOf(ch)
            if (digit < 0) throw ResolveFailure.InvalidInput()
            id = id * 64 + digit
        }
        return id.toString()
    }

    /**
     * 扫所有 `<script data-sjs>` 里的 JSON，找承载目标 media 的那一块。
     * 先用字符串包含做快速过滤——整页几十个 script，逐个 parse 会很慢。
     */
    private fun findMedia(html: String, mediaId: String): JsonObject? {
        val scripts = SJS_SCRIPT.findAll(html)
        for (match in scripts) {
            val body = match.groupValues[1].trim()
            if (!body.startsWith("{")) continue
            if (mediaId !in body) continue
            val element = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: continue
            findMediaNode(element, mediaId)?.let { return it }
        }
        return null
    }

    private fun findMediaNode(element: JsonElement, mediaId: String): JsonObject? {
        when (element) {
            is JsonObject -> {
                // 未登录视角的媒体对象优先——这也是为什么 Googlebot UA 能拿到内容。
                (element["if_not_gated_logged_out"] as? JsonObject)?.let { inner ->
                    if (matchesId(inner, mediaId)) return inner
                }
                if (matchesId(element, mediaId) && hasMediaPayload(element)) return element
                for (child in element.values) {
                    findMediaNode(child, mediaId)?.let { return it }
                }
            }
            is JsonArray -> {
                for (child in element) {
                    findMediaNode(child, mediaId)?.let { return it }
                }
            }
            else -> Unit
        }
        return null
    }

    private fun matchesId(obj: JsonObject, mediaId: String): Boolean {
        val pk = obj.stringOrNull("pk")
        val id = obj.stringOrNull("id")
        return pk == mediaId || id == mediaId || id?.startsWith("${mediaId}_") == true
    }

    private fun hasMediaPayload(obj: JsonObject): Boolean =
        obj.containsKey("image_versions2") ||
            obj.containsKey("carousel_media") ||
            obj.containsKey("video_versions")

    private fun collectImages(media: JsonObject): List<ResolvedImage> {
        val carousel = media["carousel_media"] as? JsonArray
        if (carousel != null) {
            val items = carousel.mapNotNull { node ->
                (node as? JsonObject)?.let(::singleImage)
            }
            logger.info(LogStage.PARSE, "carousel 解析", "total" to carousel.size, "images" to items.size)
            return items
        }
        return listOfNotNull(singleImage(media))
    }

    /** 单个 media → 一张图。带 video_versions 的是视频项，本 App 只收图文，直接跳过。 */
    private fun singleImage(media: JsonObject): ResolvedImage? {
        if (media.containsKey("video_versions")) return null

        val candidates = (media["image_versions2"] as? JsonObject)?.get("candidates") as? JsonArray
        if (candidates != null) {
            val best = pickLargest(candidates)
            if (best != null) {
                return ResolvedImage(
                    displayUrl = best.url,
                    originalCandidates = listOf(best.url),
                    width = best.width,
                    height = best.height,
                )
            }
        }

        val fallback = media.stringOrNull("display_url") ?: return null
        return ResolvedImage(displayUrl = fallback, originalCandidates = listOf(fallback))
    }

    private data class Candidate(val url: String, val width: Int, val height: Int)

    /**
     * candidates 是同一个文件的多档尺寸，取最宽的一档就是原图。
     * 注意过滤掉 `stp=c0.xxx` 这类占位图。
     */
    private fun pickLargest(candidates: JsonArray): Candidate? =
        candidates.asSequence()
            .mapNotNull { node ->
                val obj = node as? JsonObject ?: return@mapNotNull null
                val url = obj.stringOrNull("url") ?: return@mapNotNull null
                if (url.contains("stp=c0")) return@mapNotNull null
                Candidate(
                    url = url,
                    width = (obj["width"] as? JsonPrimitive)?.intOrNull ?: 0,
                    height = (obj["height"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }
            .maxByOrNull { it.width }

    /**
     * 拿不到 media 时判断到底是哪种失败。
     * 分开报的意义在于：给用户的提示完全不一样——"换网络"和"帖删了"是两回事。
     */
    private fun classifyFailure(html: String): ResolveFailure {
        val lowered = html.lowercase()
        return when {
            "checkpoint" in lowered || "challenge" in lowered ->
                ResolveFailure.RequiresWebView("Instagram 触发了人机校验，建议改走内置浏览器")
            "login" in lowered && "image_versions2" !in lowered ->
                ResolveFailure.RequiresWebView("Instagram 要求登录才能查看该内容")
            html.length < 20_000 ->
                ResolveFailure.Network("Instagram 返回了空页面，可能是网络线路被阻断")
            else ->
                ResolveFailure.StructureChanged("页面结构里找不到目标帖子（Instagram 可能调整了页面结构）")
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private companion object {
        /** 关键：伪装成搜索引擎爬虫，Instagram 才会对未登录请求吐出完整内容。 */
        const val GOOGLEBOT_UA = "Googlebot/2.1 (+http://www.google.com/bot.html)"

        /** shortcode 的字母表，顺序不能改。 */
        const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        val SJS_SCRIPT = Regex(
            """<script[^>]*data-sjs[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
    }
}
