package com.shiying.app.data.store

import android.content.Context
import com.shiying.app.core.Constants
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

enum class UsageStatus { RUNNING, DONE, FAILED }

/**
 * 一次「拿帖子里的图做了某个操作」的记录。
 *
 * 记的是**当时**发生了什么，而不是现在的状态，所以卡名单独存快照：
 * 卡后来改名或被删，都不该让历史记录跟着改口。
 *
 * [imageIndex] / [imageUrl] 记的是帖子里的第几张图——只有链接，
 * 事后回看不到底是哪张，溯源就断在帖子这一层了。
 */
data class UsageRecord(
    val id: String,
    val createdAt: Long,
    val platform: String,
    /** ★ 原帖链接。小红书带 xsec_token，会随时间失效；这是平台限制，不是记录缺陷。 */
    val sourceUrl: String,
    val postId: String,
    val postTitle: String? = null,
    val postAuthor: String? = null,
    val imageIndex: Int = 0,
    val imageUrl: String? = null,
    /** [TaskType.key]，反推记 "analyze"。 */
    val action: String,
    /** card / photo / none */
    val faceKind: String = FACE_NONE,
    /** ★ 用的人物卡 id 与当时的名字快照。 */
    val cardId: String? = null,
    val cardName: String? = null,
    val status: UsageStatus = UsageStatus.RUNNING,
    val error: String? = null,
    /** 反推文本 / 手写提示词，只有这两种动作有。 */
    val promptText: String? = null,
    val resultNames: List<String> = emptyList(),
) {
    val isFailed: Boolean get() = status == UsageStatus.FAILED

    companion object {
        const val FACE_CARD = "card"
        const val FACE_PHOTO = "photo"
        const val FACE_NONE = "none"

        const val ACTION_ANALYZE = "analyze"
    }
}

/**
 * 使用记录：解析出来的图被谁、用什么脸、做了什么。
 *
 * 为什么不复用相册表（[AlbumItem]）：一次任务生成 4 张图会拆成 4 条相册条目，
 * 链接会被重复记 4 遍；而反推只产出文本、没有图，在相册里根本没有位置。
 * 「操作次数」和「图片数量」本来就不是一个数，硬塞进一张表迟早两件事都做不好。
 */
class UsageStore(
    context: Context,
    private val logger: Logger,
) {

    private val file = File(context.filesDir, FILE_NAME)

    private val _records = MutableStateFlow<List<UsageRecord>>(emptyList())
    val records: StateFlow<List<UsageRecord>> = _records.asStateFlow()

    fun load() {
        _records.value = JsonFile.readElements(file).mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            UsageRecord(
                id = obj.str("id"),
                createdAt = obj.longOr("createdAt"),
                platform = obj.str("platform"),
                sourceUrl = obj.str("sourceUrl"),
                postId = obj.str("postId"),
                postTitle = obj.strOrNull("postTitle"),
                postAuthor = obj.strOrNull("postAuthor"),
                imageIndex = obj.intOr("imageIndex"),
                imageUrl = obj.strOrNull("imageUrl"),
                action = obj.str("action"),
                faceKind = obj.str("faceKind", UsageRecord.FACE_NONE),
                cardId = obj.strOrNull("cardId"),
                cardName = obj.strOrNull("cardName"),
                status = runCatching { UsageStatus.valueOf(obj.str("status", "DONE")) }
                    .getOrDefault(UsageStatus.DONE),
                error = obj.strOrNull("error"),
                promptText = obj.strOrNull("promptText"),
                resultNames = obj.strList("resultNames"),
            ).takeIf { it.id.isNotBlank() }
        }.map {
            // 上次进程被杀时留下的 RUNNING 永远等不到回填，标失败比让界面上一直挂着更诚实
            if (it.status == UsageStatus.RUNNING) {
                it.copy(status = UsageStatus.FAILED, error = "上次未完成（应用被关闭）")
            } else it
        }.sortedByDescending { it.createdAt }

        logger.info(LogStage.STORE, "使用记录已加载", "count" to _records.value.size)
    }

    /** 操作发起时落一条。返回 id 供结果回填。 */
    suspend fun start(record: UsageRecord): String {
        val withId = if (record.id.isNotBlank()) record
        else record.copy(id = "us_" + System.currentTimeMillis().toString(36) + (100..999).random())

        _records.value = (listOf(withId) + _records.value).take(Constants.USAGE_MAX_KEEP)
        persist()
        logger.info(
            LogStage.STORE, "记录操作",
            "action" to withId.action, "platform" to withId.platform,
            "face" to withId.faceKind, "card" to (withId.cardName ?: "-"),
        )
        return withId.id
    }

    /** 一次操作直接定稿（反推这类没有中间状态的动作）。 */
    suspend fun record(record: UsageRecord) {
        start(record.copy(status = UsageStatus.DONE))
    }

    suspend fun finish(id: String, resultNames: List<String>) = update(id) {
        it.copy(status = UsageStatus.DONE, resultNames = resultNames, error = null)
    }

    suspend fun fail(id: String, message: String) = update(id) {
        it.copy(status = UsageStatus.FAILED, error = message)
    }

    /** 相册图反查出处：查看器上用，只取最近一条。 */
    fun byResultName(imageName: String): UsageRecord? =
        _records.value.firstOrNull { imageName in it.resultNames }

    suspend fun clearAll() {
        _records.value = emptyList()
        persist()
        logger.info(LogStage.STORE, "使用记录已清空")
    }

    private suspend fun update(id: String, block: (UsageRecord) -> UsageRecord) {
        _records.value = _records.value.map { if (it.id == id) block(it) else it }
        persist()
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        val elements = _records.value.map { r ->
            buildJsonObject {
                put("id", r.id)
                put("createdAt", r.createdAt)
                put("platform", r.platform)
                put("sourceUrl", r.sourceUrl)
                put("postId", r.postId)
                r.postTitle?.let { put("postTitle", it) }
                r.postAuthor?.let { put("postAuthor", it) }
                put("imageIndex", r.imageIndex)
                r.imageUrl?.let { put("imageUrl", it) }
                put("action", r.action)
                put("faceKind", r.faceKind)
                r.cardId?.let { put("cardId", it) }
                r.cardName?.let { put("cardName", it) }
                put("status", r.status.name)
                r.error?.let { put("error", it) }
                r.promptText?.let { put("promptText", it) }
                put("resultNames", jsonStringArray(r.resultNames))
            }
        }
        runCatching { JsonFile.writeElements(file, elements) }
            .onFailure { logger.warn(LogStage.STORE, "使用记录落盘失败", "err" to (it.message ?: "-")) }
    }

    private companion object {
        const val FILE_NAME = "usage-records.json"
    }
}
