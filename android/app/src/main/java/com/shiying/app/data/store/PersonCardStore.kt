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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * 人物卡。
 *
 * 一张卡里其实有两种图：
 * - 源图（用户上传的 1~5 张，用来生成卡）
 * - 成品三视图卡（生成结果，或用户直接导入的成品）
 *
 * 两者放在同一个 `imageNames` 列表里，靠 `sourceCount` 分界：
 * 生成出来的卡 = 源图在前 + 成品在最后；导入的成品卡 `sourceCount = 0`，整列表就是成品。
 * 这样下游只有一个列表要处理，不必为两种情况各写一条分支。
 */
data class PersonCard(
    val id: String,
    val name: String,
    val imageNames: List<String>,
    val sourceCount: Int,
    val isDefault: Boolean,
    val createdAt: Long,
    val genError: String? = null,
) {
    /** 展示/换脸时用的身份图：成品三视图优先，没生成出来就退回最后一张源图。 */
    val coverName: String? get() = imageNames.lastOrNull()

    /** 三视图是否已就绪。导入的卡（sourceCount=0）天然就绪。 */
    val hasCardImage: Boolean get() = sourceCount == 0 || imageNames.size > sourceCount
}

class PersonCardStore(
    context: Context,
    private val imageStore: ImageStore,
    private val logger: Logger,
) {

    private val file = File(context.filesDir, FILE_NAME)

    private val _cards = MutableStateFlow<List<PersonCard>>(emptyList())
    val cards: StateFlow<List<PersonCard>> = _cards.asStateFlow()

    /** 启动时调一次，把磁盘上的卡读进内存。 */
    fun load() {
        _cards.value = JsonFile.readElements(file).mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            PersonCard(
                id = obj.str("id"),
                name = obj.str("name", "人物卡"),
                imageNames = obj.strList("imageNames"),
                sourceCount = obj.intOr("sourceCount"),
                isDefault = obj.boolOr("isDefault"),
                createdAt = obj.longOr("createdAt"),
                genError = obj.strOrNull("genError"),
            ).takeIf { it.id.isNotBlank() && it.imageNames.isNotEmpty() }
        }
        logger.info(LogStage.STORE, "人物卡已加载", "count" to _cards.value.size)
    }

    fun byId(id: String?): PersonCard? = id?.let { target -> _cards.value.firstOrNull { it.id == target } }

    fun defaultCard(): PersonCard? =
        _cards.value.firstOrNull { it.isDefault } ?: _cards.value.firstOrNull()

    /**
     * 新建卡。`skipGenerate = true` 表示导入成品卡——此时传入的图就是成品，不触发三视图生成。
     * 返回 null 表示超过数量上限。
     */
    suspend fun create(sourceNames: List<String>, name: String?, skipGenerate: Boolean): PersonCard? {
        if (_cards.value.size >= Constants.PERSON_CARD_MAX_COUNT) return null

        val total = System.currentTimeMillis()
        val hasDefault = _cards.value.any { it.isDefault }
        val card = PersonCard(
            id = "pc_" + total.toString(36) + (1000..9999).random(),
            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: suggestName(total),
            imageNames = sourceNames,
            sourceCount = if (skipGenerate) 0 else sourceNames.size,
            isDefault = !hasDefault,
            createdAt = total,
        )
        _cards.value = _cards.value + card
        persist()
        logger.info(
            LogStage.STORE, "人物卡已创建",
            "name" to card.name,
            "sources" to card.sourceCount,
            "imported" to skipGenerate,
        )
        return card
    }

    suspend fun attachCardImage(id: String, imageName: String) = mutate(id) {
        it.copy(imageNames = it.imageNames + imageName, genError = null)
    }

    suspend fun setGenError(id: String, error: String) = mutate(id) { it.copy(genError = error) }

    suspend fun clearGenError(id: String) = mutate(id) { it.copy(genError = null) }

    suspend fun rename(id: String, name: String) {
        val next = name.trim()
        if (next.isEmpty()) return
        mutate(id) { it.copy(name = next) }
    }

    suspend fun setDefault(id: String) {
        _cards.value = _cards.value.map { it.copy(isDefault = it.id == id) }
        persist()
    }

    suspend fun delete(id: String) {
        val card = byId(id) ?: return
        _cards.value = _cards.value.filterNot { it.id == id }
        // 删掉默认卡后，把默认身份顺移给剩下第一张，避免下次换脸没有默认项。
        if (card.isDefault) {
            val next = _cards.value.firstOrNull()
            if (next != null) _cards.value = _cards.value.map { it.copy(isDefault = it.id == next.id) }
        }
        imageStore.deleteAll(card.imageNames)
        persist()
        logger.info(LogStage.STORE, "人物卡已删除", "id" to id)
    }

    suspend fun clearAll() {
        val all = _cards.value.flatMap { it.imageNames }
        _cards.value = emptyList()
        imageStore.deleteAll(all)
        persist()
    }

    private suspend fun mutate(id: String, block: (PersonCard) -> PersonCard) {
        _cards.value = _cards.value.map { if (it.id == id) block(it) else it }
        persist()
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        val elements = _cards.value.map { card ->
            buildJsonObject {
                put("id", card.id)
                put("name", card.name)
                put("imageNames", jsonStringArray(card.imageNames))
                put("sourceCount", card.sourceCount)
                put("isDefault", card.isDefault)
                put("createdAt", card.createdAt)
                card.genError?.let { put("genError", it) }
            }
        }
        runCatching { JsonFile.writeElements(file, elements) }
            .onFailure { logger.warn(LogStage.STORE, "人物卡落盘失败", "err" to (it.message ?: "-")) }
    }

    companion object {
        private const val FILE_NAME = "person-cards.json"

        /**
         * 自动建议的卡名（PC 端 `suggestCardName()` 的同款规则）。
         * 建卡面板预填它，用户不想改就直接用；`create` 的兜底也走这里，两处不会漂。
         */
        fun suggestName(seed: Long = System.currentTimeMillis()): String =
            "人物卡 " + seed.toString(36).takeLast(4).uppercase()
    }
}
