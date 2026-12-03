package com.shiying.app.resolve

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * 小红书 `__INITIAL_STATE__` 的纯解析逻辑。
 *
 * 单独成文件的原因有两个：
 * 1. 这段逻辑最容易坏——平台一改版就得动它，必须能离线测。这里不碰网络、不碰 Context、不碰日志，
 *    喂一段 JSON 就能验证。
 * 2. 新旧两套页面结构的差异全集中在这里，其它层不该感知。
 *
 * 两套结构（2026-11 实测）：
 * - 新版 `rednote.com`（Vue SSR）：`noteData.data.noteData`
 * - 旧版 `xiaohongshu.com`（React SSR）：`noteDetailMap[noteId].note`
 */
internal object XhsStateParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 解析结果。`structure` 只用于日志——排查时要能一眼看出命中的是哪套页面。 */
    internal data class ParsedNote(
        val structure: String,
        val noteId: String?,
        val title: String?,
        val author: String?,
        val images: List<ResolvedImage>,
    )

    fun parse(stateText: String, urlNoteId: String?): ParsedNote {
        val root = parseJson(stateText)
        val located = locate(root, urlNoteId) ?: throw diagnose(root)

        val note = located.note
        val imageList = note["imageList"] as? JsonArray
            ?: throw ResolveFailure.StructureChanged("笔记里没有 imageList 字段")

        val images = imageList.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val raw = displayUrlOf(obj) ?: return@mapNotNull null
            val fileId = obj.stringOrNull("fileId")

            ResolvedImage(
                // 预览也走源图链，不用平台下发的展示地址。
                // 展示地址（rednotecdn 的 `!rnh5jpg`、webpic 的 `!nd_dft_*` 这类处理规格）是
                // 服务端叠了「小红书」水印的版本，只在预览里出现会让人以为素材提下来就是脏图。
                // 源图链实测 bd/hw/ci 三个节点返回同一份无水印原图；拿不到 fileId 时才退回展示地址
                // （新结构给的是明文 http，OkHttp 在 Android 上会拒绝，所以要统一升级 https）。
                displayUrl = sourceUrl(raw, fileId) ?: httpsify(raw),
                originalCandidates = originalCandidates(raw, fileId),
                width = obj["width"]?.let { (it as? JsonPrimitive)?.intOrNull },
                height = obj["height"]?.let { (it as? JsonPrimitive)?.intOrNull },
            )
        }

        if (images.isEmpty()) {
            throw ResolveFailure.StructureChanged("imageList 存在但没抠出任何图片地址")
        }

        val author = (note["user"] as? JsonObject)?.let {
            // 新结构把字段名改成了大写的 N，两个都要认。
            it.stringOrNull("nickname") ?: it.stringOrNull("nickName")
        }

        return ParsedNote(
            structure = located.structure,
            noteId = note.stringOrNull("noteId") ?: urlNoteId,
            title = note.stringOrNull("title"),
            author = author,
            images = images,
        )
    }

    // ---------------------------------------------------------------- JSON

    /**
     * 小红书会把 JS 的 `undefined` 字面量直接写进 JSON（不是合法 JSON），先消毒。
     * 万一还是失败，退一步裁到最后一个 `}` 再试一次——比直接报"结构变了"多一次机会。
     */
    private fun parseJson(text: String): JsonElement {
        val cleaned = sanitizeUndefined(text)
        runCatching { json.parseToJsonElement(cleaned) }.onSuccess { return it }

        val lastBrace = cleaned.lastIndexOf('}')
        if (lastBrace <= 0) throw ResolveFailure.StructureChanged("__INITIAL_STATE__ 是空内容")

        return runCatching { json.parseToJsonElement(cleaned.substring(0, lastBrace + 1)) }
            .getOrElse { throw ResolveFailure.StructureChanged("__INITIAL_STATE__ 解析失败：${it.message}") }
    }

    private fun sanitizeUndefined(text: String): String =
        text.replace(Regex(""":\s*undefined"""), ":null")
            .replace(Regex("""\[\s*undefined"""), "[null")

    // ---------------------------------------------------------------- 笔记定位

    private data class Located(val structure: String, val note: JsonObject)

    private fun locate(root: JsonElement, noteId: String?): Located? {
        findModern(root)?.let { return Located("noteData.data.noteData", it) }
        findLegacy(root, noteId)?.let { return Located("noteDetailMap", it) }
        return null
    }

    private fun findModern(root: JsonElement): JsonObject? {
        val holder = findKey(root, "noteData") as? JsonObject ?: return null
        val note = (holder["data"] as? JsonObject)?.get("noteData") as? JsonObject ?: return null
        return note.takeIf { it["imageList"] is JsonArray }
    }

    /** 旧版外层包装历史上有过变化，逐层放宽，别死认一个路径。 */
    private fun findLegacy(root: JsonElement, noteId: String?): JsonObject? {
        val noteMap = findKey(root, "noteDetailMap") as? JsonObject ?: return null
        val entry = (noteId?.let { noteMap[it] } as? JsonObject)
            ?: noteMap.values.firstOrNull() as? JsonObject
            ?: return null
        return entry["note"] as? JsonObject ?: entry
    }

    /**
     * 找不到笔记时判到底是哪种失败。
     *
     * 必须分开报——「结构变了」是要我们修代码，「笔记被删了」是用户不用重试。
     * 之前统一报「笔记不存在」，会让平台改版看起来像用户链接坏了。
     */
    private fun diagnose(root: JsonElement): ResolveFailure {
        val holder = findKey(root, "noteData") as? JsonObject

        val rawNote = (holder?.get("data") as? JsonObject)?.get("noteData") as? JsonObject
        if (rawNote != null && rawNote.isEmpty()) {
            return ResolveFailure.PostUnavailable("这篇笔记不存在、已删除或不可见")
        }

        val code = ((holder?.get("errorNoteData") as? JsonObject)
            ?.get("routeQuery") as? JsonObject)
            ?.stringOrNull("code")
        if (code != null && code != "200" && code != "0") {
            return ResolveFailure.PostUnavailable("笔记打不开了（平台返回 code=$code）")
        }

        if (holder.boolOrNull("hasError") == true) {
            return ResolveFailure.PostUnavailable("笔记打不开了（平台标记为不可见）")
        }

        return ResolveFailure.StructureChanged("页面里没找到笔记数据，小红书可能又改了页面结构")
    }

    private fun findKey(element: JsonElement, key: String): JsonElement? {
        when (element) {
            is JsonObject -> {
                element[key]?.let { return it }
                element.values.forEach { child -> findKey(child, key)?.let { return it } }
            }
            is JsonArray -> element.forEach { child -> findKey(child, key)?.let { return it } }
            else -> Unit
        }
        return null
    }

    // ---------------------------------------------------------------- 图片地址

    /**
     * 取图片的展示地址。新旧结构的字段名完全不同，按可用性依次降级。
     *
     * 新结构的 infoList 里带 `imageScene`：`H5_DTL` 是详情大图（约 242KB），
     * `H5_PRV` 是 240px 缩略图。优先用 DTL——PRV 的 https 版本实测 403。
     */
    private fun displayUrlOf(obj: JsonObject): String? =
        obj.stringOrNull("urlDefault")      // 旧结构：详情大图
            ?: obj.stringOrNull("urlPre")   // 旧结构：预览图
            ?: obj.stringOrNull("url")      // 新结构：与 H5_DTL 同一个地址
            ?: infoUrl(obj, SCENE_DETAIL)   // 新结构：按场景挑
            ?: firstInfoUrl(obj)            // 兜底：infoList 第一条
            ?: traceIdUrl(obj)              // 最后兜底：traceId 拼 CDN

    private fun infoUrl(obj: JsonObject, scene: String): String? {
        val infoList = obj["infoList"] as? JsonArray ?: return null
        return infoList.asSequence()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.stringOrNull("imageScene") == scene }
            ?.stringOrNull("url")
    }

    private fun firstInfoUrl(obj: JsonObject): String? {
        val infoList = obj["infoList"] as? JsonArray ?: return null
        return infoList.asSequence()
            .mapNotNull { (it as? JsonObject)?.stringOrNull("url") }
            .firstOrNull()
    }

    private fun traceIdUrl(obj: JsonObject): String? {
        val traceId = obj.stringOrNull("traceId") ?: return null
        return "https://sns-img-bd.xhscdn.com/$traceId"
    }

    /**
     * 从展示地址还原源图地址。
     *
     * 平台给的是「展示规格」——形如：
     *   https://sns-web-i10.rednotecdn.com/202611212212/<hash>/1040g2sg...!rnh5jpg
     * `!` 后面是 CDN 的图片处理指令（缩放 + 降质 + 转 webp，同时叠「小红书」水印），
     * `?` 后面是查询参数，两者都不是文件名的一部分，必须切掉。
     *
     * 切出文件名再拼源图域名，拿到的就是作者上传的那份原图——实测无水印。
     */
    private fun sourceUrl(rawUrl: String, fileId: String?): String? =
        fileToken(rawUrl, fileId)?.let { "$SOURCE_HOST/$it" }

    /** 返回多个候选域名按顺序试——单节点 403 是常态。 */
    private fun originalCandidates(rawUrl: String, fileId: String?): List<String> {
        val token = fileToken(rawUrl, fileId) ?: return listOf(httpsify(rawUrl))
        return listOf(
            "$SOURCE_HOST/$token",
            "https://ci.xiaohongshu.com/$token",
            "https://sns-img-hw.xhscdn.com/$token",
        )
    }

    /**
     * 源图文件名：新结构直接给在 `fileId` 里，旧结构没有这个字段、从展示地址里抠。
     *
     * 只认 `1040g` 开头的 token——livePhoto、极老的分享图是另一套命名，拼源图域名只会 404，
     * 这种情况返回 null，调用方退回平台展示地址。
     */
    private fun fileToken(rawUrl: String, fileId: String?): String? =
        (fileId?.takeIf { it.isNotBlank() } ?: tokenFromUrl(rawUrl))
            ?.takeIf { it.startsWith(FILE_TOKEN_PREFIX) }

    private fun tokenFromUrl(url: String): String? =
        url.substringBefore('!')
            .substringBefore('?')
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() }

    private fun httpsify(url: String): String =
        if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject?.boolOrNull(key: String): Boolean? =
        (this?.get(key) as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

    private const val SCENE_DETAIL = "H5_DTL"

    /**
     * 源图域名。实测 bd / hw / ci 三个节点返回的是同一份无水印原图，
     * 区别只在可用性，所以预览和下载都优先用这一个。
     */
    private const val SOURCE_HOST = "https://sns-img-bd.xhscdn.com"

    /** 小红书 CDN 上原图的文件名前缀，用来判断这个 token 值不值得拼原图域名。 */
    private const val FILE_TOKEN_PREFIX = "1040g"
}
