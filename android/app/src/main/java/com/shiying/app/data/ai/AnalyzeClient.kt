package com.shiying.app.data.ai

import com.shiying.app.core.Constants
import com.shiying.app.core.Prompts
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import com.shiying.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 反推（视觉理解）。
 *
 * 走 OpenAI 兼容的 `chat/completions`，与 PC 端同一套协议、同一套参数
 * （`temperature=0.7`、`max_tokens=1200`），保证同样的图在两端拿到接近的提示词。
 * 反推有自己的 baseUrl / key / model，不再和生图共用。
 */
class AnalyzeClient(
    private val client: OkHttpClient,
    private val settings: SettingsRepository,
    private val logger: Logger,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * 视觉模型「看图 + 输出 1200 token」本来就慢，中转站实测常超 15 秒。
     * 按 ×2 余量给到 120 秒，和 PC 端的 90s 同一思路。
     * 复用同一个连接池，只是把读超时放宽，不会额外开线程。
     */
    private val longClient: OkHttpClient by lazy {
        val seconds = (Constants.ANALYZE_TIMEOUT / 1000).toInt()
        client.newBuilder()
            .readTimeout(seconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(seconds.toLong(), TimeUnit.SECONDS)
            .build()
    }

    suspend fun analyze(imageDataUrl: String, profile: Prompts.Profile): String = withContext(Dispatchers.IO) {
        val config = settings.current()
        val api = config.analyze
        if (!api.isConfigured) {
            throw AnalyzeException("反推接口还没配置 API Key，先到设置里填一下")
        }

        val body = buildJsonObject {
            put("model", api.model)
            put("temperature", 0.7)
            put("max_tokens", ANALYZE_MAX_TOKENS)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", Prompts.analyzeSystem(profile))
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject { put("url", imageDataUrl) })
                        })
                    })
                })
            })
        }

        val url = api.baseUrl.trimEnd('/') + "/chat/completions"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${api.apiKey}")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()

        val started = System.currentTimeMillis()
        logger.info(
            LogStage.AI, "反推请求",
            "model" to api.model,
            "profile" to profile.label,
            "imageKB" to (imageDataUrl.length / 1024 / 1.37).toInt(),
        )

        val response = runCatching { longClient.newCall(request).execute() }.getOrElse {
            logger.error(LogStage.AI, "反推请求异常", it)
            throw AnalyzeException("请求失败：${it.message}")
        }

        response.use { resp ->
            val text = resp.body.string()
            val cost = System.currentTimeMillis() - started

            if (!resp.isSuccessful) {
                logger.error(
                    LogStage.AI, "反推返回错误",
                    "code" to resp.code,
                    "cost" to "${cost}ms",
                    "body" to text.take(200),
                )
                throw AnalyzeException(explainHttpError(resp.code, text))
            }

            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

            // 与生图那边同理：错误也可能挂在 HTTP 200 上，不识别就变成"模型返回为空"
            root?.errorMessage()?.let { message ->
                logger.error(LogStage.AI, "反推返回错误对象", "cost" to "${cost}ms", "body" to text.take(200))
                throw AnalyzeException(message)
            }

            val prompt = runCatching {
                root?.get("choices")?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("message")
                    ?.jsonObject?.get("content")
                    ?.jsonPrimitive?.content
            }.getOrNull()?.trim()

            if (prompt.isNullOrBlank()) {
                logger.error(LogStage.AI, "反推返回为空", "body" to text.take(200))
                throw AnalyzeException("模型返回为空，换个方案或稍后重试")
            }

            logger.info(
                LogStage.AI, "反推完成",
                "chars" to prompt.length,
                "cost" to "${cost}ms",
            )
            return@withContext prompt
        }
    }

    /** 把 HTTP 状态码翻译成人话——比直接甩 429 有用得多。 */
    private fun explainHttpError(code: Int, body: String): String = when (code) {
        401, 403 -> "反推 API Key 无效或没有权限（HTTP $code）"
        404 -> "反推接口地址不对，检查设置里的 Base URL（HTTP 404）"
        429 -> "请求太频繁，被限流了，等一会儿再试"
        in 500..599 -> "服务商那边出错了（HTTP $code），稍后重试"
        else -> "请求失败（HTTP $code）：${body.take(120)}"
    }

    /** 顶层 `error` 字段 → 能给人看的一句话。 */
    private fun kotlinx.serialization.json.JsonObject.errorMessage(): String? {
        val err = this["error"] ?: return null
        val detail = (err as? kotlinx.serialization.json.JsonObject)
            ?.let { (it["message"] as? kotlinx.serialization.json.JsonPrimitive)?.content }
            ?: (err as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            detail.isNullOrBlank() -> "反推失败：服务端返回了错误对象，详情见日志"
            detail.contains("api key", ignoreCase = true) || detail.contains("unauthorized", ignoreCase = true) ->
                "反推 API Key 无效或已过期，去设置里换一把（服务端原话：$detail）"
            else -> "反推失败：$detail"
        }
    }

    private companion object {
        const val ANALYZE_MAX_TOKENS = 1200
        val JSON_MEDIA = "application/json".toMediaType()
    }
}

class AnalyzeException(message: String) : Exception(message)
