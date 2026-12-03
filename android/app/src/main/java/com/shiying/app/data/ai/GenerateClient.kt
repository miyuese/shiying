package com.shiying.app.data.ai

import com.shiying.app.core.Constants
import com.shiying.app.core.Prompts
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import com.shiying.app.data.settings.SettingsRepository
import com.shiying.app.data.store.TaskType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 一次生图请求。
 *
 * [source] 是构图与场景参考（第一张永远是底图），[faces] 是面部身份参考。
 * 这个顺序不能反——提示词里「图1 是场景、第二张起是脸」是硬约定，
 * 反了会把场景脸换到人物卡上（PC 端踩过这个坑，注释至今留着）。
 */
data class GenerateRequest(
    val prompt: String,
    val type: TaskType,
    val source: List<ByteArray> = emptyList(),
    val faces: List<ByteArray> = emptyList(),
    val aspectRatio: String = "3:4",
    val quality: String = "1K",
    /**
     * 配图用哪一种「生活切面」。非空即走配图模板——一次请求只出一张，
     * 所以这里不需要再用「批次」区分人像/配图，也不再需要张数。
     */
    val suiteMood: Prompts.SceneMood? = null,
    /** 覆盖默认尺寸表（配图按底图比例算，见 [Constants.sizeForSource]）。 */
    val sizeOverride: String? = null,
    /**
     * [sizeOverride] 被接口拒绝时的退路（官方三档之一，见 [Constants.officialSizeFor]）。
     * 为空表示不重试——只有配图会传，其它类型本来就是官方尺寸。
     */
    val fallbackSize: String? = null,
)

class GenerateResult(val images: List<ByteArray>, val model: String)

/**
 * 生图（OpenAI 兼容 `images/edits`）。
 *
 * 迁移要点：
 * - 多图输入靠重复 append 同一个 `image` 字段，第一张保名 `source.png`（对文件名敏感的服务商要这个）
 * - 中转站有两种形态：同步等结果、异步给 task_id；两种都要处理，只认一种早晚会遇到「一直转圈」
 * - 返回可能是 b64_json、url、output、images 四种结构，逐个兜
 */
class GenerateClient(
    private val client: OkHttpClient,
    private val settings: SettingsRepository,
    private val logger: Logger,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val longClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(Constants.GENERATE_TIMEOUT, TimeUnit.MILLISECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    suspend fun generate(
        request: GenerateRequest,
        onProgress: (Int, String?) -> Unit = { _, _ -> },
    ): GenerateResult = withContext(Dispatchers.IO) {
        val config = settings.current()
        val api = config.image
        if (!api.isConfigured) throw GenerateException("生图接口还没配置 API Key，先到设置里填一下")

        val prompt = buildPrompt(request)
        val hiQuality = request.quality == "2K" || request.quality == "4K"
        val useRatioQuality = hiQuality

        val size = request.sizeOverride
            ?: if (useRatioQuality) request.aspectRatio
            else Constants.ASPECT_RATIOS[request.aspectRatio] ?: "1024x1024"
        val qualityApi = if (useRatioQuality) Constants.QUALITY_TO_API[request.quality] else null

        val imageCount = request.source.size + request.faces.size
        val totalBytes = request.source.sumOf { it.size } + request.faces.sumOf { it.size }
        val meta = "model=${api.model} size=$size images=$imageCount(${totalBytes / 1024}KB) prompt=${prompt.length}字"

        onProgress(25, "提交请求…")
        val started = System.currentTimeMillis()

        val url = api.baseUrl.trimEnd('/') + "/images/edits"

        suspend fun submit(withSize: String): Pair<okhttp3.Response, String> {
            val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", api.model)
                .addFormDataPart("prompt", prompt)
                .addFormDataPart("size", withSize)
                .apply { qualityApi?.let { addFormDataPart("quality", it) } }
                .addFormDataPart("n", "1")
                // 大图走 url：base64 体积再涨 33%，拖慢接收；画质由 size/quality 决定，与传输方式无关
                .addFormDataPart("response_format", if (useRatioQuality) "url" else "b64_json")

            request.source.forEachIndexed { i, bytes ->
                form.addFormDataPart("image", if (i == 0) "source.png" else "source-$i.png", bytes.toImagePart())
            }
            request.faces.forEachIndexed { i, bytes ->
                form.addFormDataPart("image", if (i == 0) "face.png" else "face-$i.png", bytes.toImagePart())
            }

            val httpRequest = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${api.apiKey}")
                .post(form.build())
                .build()

            val response = runCatching { longClient.newCall(httpRequest).execute() }.getOrElse {
                logger.error(LogStage.AI, "生图请求异常", it, "detail" to meta)
                throw GenerateException("请求失败：${it.message}｜$meta")
            }
            return response to response.use { it.body.string() }
        }

        logger.info(LogStage.AI, "生图请求", "type" to request.type.key, "detail" to meta)
        var (response, text) = submit(size)

        // 配图的尺寸是按底图比例现算的，中转站不一定都收。被拒时换官方档再试一次，
        // 否则用户看到的是"改完就生成不了了"——这是体验事故，不是功能问题。
        val fallback = request.fallbackSize
        if (!response.isSuccessful && fallback != null && fallback != size && looksLikeSizeRejection(text)) {
            logger.warn(LogStage.AI, "尺寸不被接受，改用官方档重试", "size" to size, "fallback" to fallback)
            onProgress(30, "换一个尺寸重试…")
            val retried = submit(fallback)
            response = retried.first
            text = retried.second
        }

        val headerMs = System.currentTimeMillis() - started

        if (!response.isSuccessful) {
            logger.error(
                LogStage.AI, "生图返回错误",
                "code" to response.code, "detail" to meta,
                "body" to text.take(200),
            )
            throw GenerateException(explainHttpError(response.code, text))
        }

        onProgress(35, "读取响应…")
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw GenerateException("响应不是 JSON：${text.take(120)}")

        // 有的中转站错误也用 HTTP 200 返回（{"error":{...}}）。不识别的话，
        // 用户看到的是"生图返回为空"，而真实原因是 Key 失效或额度用完。
        root.errorMessage()?.let { message ->
            logger.error(LogStage.AI, "生图返回错误对象", "detail" to meta, "body" to text.take(200))
            throw GenerateException(message)
        }

        // 1) 同步返回图片
        extractImages(root).takeIf { it.isNotEmpty() }?.let {
            onProgress(65, "图片已返回")
            return@withContext GenerateResult(loadImages(it), api.model)
        }

        // 2) 异步任务 → 轮询
        val taskRef = root.string("task_id") ?: root.string("taskId") ?: root.string("id")
        if (!taskRef.isNullOrBlank()) {
            logger.info(LogStage.AI, "转为异步任务", "task" to taskRef, "cost" to "${headerMs}ms")
            val images = pollTask(api.baseUrl, taskRef, api.apiKey, onProgress)
            return@withContext GenerateResult(images, api.model)
        }

        // 3) 顶层直接给 url / output
        val loose = buildList {
            root.string("url")?.let(::add)
            root.string("output")?.let(::add)
            (root["output"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?.let { addAll(it) }
        }.filter { it.isNotBlank() }

        if (loose.isNotEmpty()) {
            onProgress(70, "下载图片…")
            return@withContext GenerateResult(loadImages(loose), api.model)
        }

        throw GenerateException("生图返回为空（$meta）")
    }

    // ------------------------------------------------------------ 提示词组装

    private fun buildPrompt(req: GenerateRequest): String {
        // 每种类型的提示词来源是固定的，不共用「request.prompt」这一个口袋：
        // 配图/人物卡/换脸各自带模板，只有重绘/自定义用外部文本。
        val base = when {
            req.suiteMood != null -> Prompts.suiteScene(req.suiteMood)
            req.type == TaskType.FACESWAP -> Prompts.faceswap()
            req.type == TaskType.REDRAW -> Prompts.redraw(req.prompt)
            req.type == TaskType.PERSON_CARD -> Prompts.PERSON_CARD
            else -> req.prompt
        }

        // 配图模板自带完整的画面与构图指令，再叠加通用图序前缀反而和它抢权重
        if (req.suiteMood != null) return base

        val prefix = when {
            req.type == TaskType.PERSON_CARD && req.source.size >= 2 ->
                Prompts.personCardPrefix(req.source.size)

            req.faces.isEmpty() -> null

            else -> Prompts.multiImagePrefix(req.source.size, req.faces.size)
        }
        return if (prefix != null) "$prefix\n\n$base" else base
    }

    /**
     * 判断失败是不是「尺寸不被接受」。
     *
     * 只看关键词不看状态码：同一个 400 也可能是图太大、字段缺失，
     * 盲目重试只会把一次失败变成两次，还得让用户多等一轮。
     */
    private fun looksLikeSizeRejection(body: String): Boolean {
        val lower = body.lowercase()
        val mentionsSize = "size" in lower || "dimension" in lower || "resolution" in lower
        val complains = "invalid" in lower || "unsupported" in lower ||
            "not support" in lower || "must be" in lower || "incorrect" in lower
        return mentionsSize && complains
    }

    // ------------------------------------------------------------ 轮询

    private suspend fun pollTask(
        baseUrl: String,
        taskRef: String,
        apiKey: String,
        onProgress: (Int, String?) -> Unit,
    ): List<ByteArray> {
        val fullUrl = if (taskRef.startsWith("http")) taskRef
        else baseUrl.trimEnd('/') + "/" + taskRef.trimStart('/')

        val deadline = System.currentTimeMillis() + Constants.GENERATE_TIMEOUT
        val startedAt = System.currentTimeMillis()
        var round = 0

        while (System.currentTimeMillis() < deadline) {
            round++
            val elapsed = (System.currentTimeMillis() - startedAt) / 1000
            onProgress((40 + round * 2).coerceAtMost(60), "生成中（已等待 ${elapsed} 秒）")

            val req = Request.Builder()
                .url(fullUrl)
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()

            val (code, body) = runCatching {
                longClient.newCall(req).execute().use { it.code to it.body.string() }
            }.getOrElse { -1 to "" }

            if (code in 200..299) {
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val status = obj?.string("status")?.lowercase()?.trim().orEmpty()
                val images = obj?.let { extractImages(it) }.orEmpty()

                if (status in FAILED) throw GenerateException("生成任务失败（status=$status）")
                if (images.isNotEmpty()) {
                    onProgress(65, "图片已返回")
                    return loadImages(images)
                }
                // status 成功但还没图 → 继续等（有的服务商状态先于图片就绪）
            }

            delay(Constants.POLL_INTERVAL)
        }
        throw GenerateException("生成超时（等了 ${Constants.GENERATE_TIMEOUT / 1000} 秒）")
    }

    // ------------------------------------------------------------ 响应解析

    /** 从各种返回结构里尽量抠出图片引用（url / dataURL / 裸 base64）。 */
    private fun extractImages(root: JsonObject): List<String> {
        val out = mutableListOf<String>()

        (root["data"] as? kotlinx.serialization.json.JsonArray)?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            obj.string("b64_json")?.let { out += "data:image/png;base64,$it" }
                ?: obj.string("url")?.let { out += it }
        }
        if (out.isNotEmpty()) return out

        (root["images"] as? kotlinx.serialization.json.JsonArray)?.forEach { el ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { out += it }
        }
        return out.map { normalize(it) }.filter { it.isNotBlank() }
    }

    private fun normalize(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("data:") || s.startsWith("http")) return s
        // 裸 base64：长度够长且只含 base64 字符
        if (s.length > 50 && s.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }) {
            return "data:image/png;base64,$s"
        }
        return s
    }

    /** 把 b64 / url 统一变成字节。url 下载失败就跳过，宁可少一张也不要整体失败。 */
    private fun loadImages(refs: List<String>): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        for (ref in refs) {
            if (ref.startsWith("data:")) {
                val b64 = ref.substringAfter(',', "")
                val bytes = runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                if (bytes != null) out += bytes
            } else if (ref.startsWith("http")) {
                val bytes = runCatching { download(ref) }.getOrNull()
                if (bytes != null) out += bytes
                else logger.warn(LogStage.AI, "结果图下载失败", "url" to ref.take(80))
            }
        }
        if (out.isEmpty()) throw GenerateException("生图返回为空")
        return out
    }

    private fun download(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        val client = client.newBuilder()
            .readTimeout(Constants.DOWNLOAD_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw GenerateException("下载结果图失败（HTTP ${resp.code}）")
            return resp.body.bytes()
        }
    }

    private fun explainHttpError(code: Int, body: String): String = when (code) {
        400 -> "请求被拒（HTTP 400），可能是多图或尺寸不支持：${body.take(140)}"
        401, 403 -> "生图 API Key 无效或没有权限（HTTP $code）"
        404 -> "生图接口地址不对，检查设置里的 Base URL（HTTP 404）"
        429 -> "请求太频繁，被限流了，等一会儿再试"
        in 500..599 -> "服务商那边出错了（HTTP $code），稍后重试"
        else -> "请求失败（HTTP $code）：${body.take(140)}"
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    /** 顶层 `error` 字段 → 能给人看的一句话。没有就返回 null。 */
    private fun JsonObject.errorMessage(): String? {
        val err = this["error"] ?: return null
        val detail = (err as? JsonObject)?.string("message")
            ?: (err as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            detail.isNullOrBlank() -> "生图失败：服务端返回了错误对象，详情见日志"
            detail.contains("api key", ignoreCase = true) || detail.contains("unauthorized", ignoreCase = true) ->
                "生图 API Key 无效或已过期，去设置里换一把（服务端原话：$detail）"
            else -> "生图失败：$detail"
        }
    }

    /**
     * 文件名固定 `.png`（对文件名敏感的服务商认这个），但 MIME 按真实字节判断——
     * 拿 JPEG 字节谎报成 png 时，少数中转站会拒收。
     */
    private fun ByteArray.toImagePart() = toRequestBody(sniffMime().toMediaType())

    private fun ByteArray.sniffMime(): String = when {
        size > 3 && this[0] == 0xFF.toByte() && this[1] == 0xD8.toByte() -> "image/jpeg"
        size > 8 && this[0] == 0x89.toByte() && this[1] == 'P'.code.toByte() -> "image/png"
        size > 12 && this[8] == 'W'.code.toByte() && this[9] == 'E'.code.toByte() -> "image/webp"
        else -> "image/png"
    }

    private companion object {
        val FAILED = setOf("failed", "error", "fail", "failure", "cancelled", "canceled", "timeout", "expired", "rejected")
    }
}

class GenerateException(message: String) : Exception(message)
