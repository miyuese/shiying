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

/** 相册条目。只记元数据，图片本体在 `ImageStore`。 */
data class AlbumItem(
    val id: String,
    val imageName: String,
    val taskType: String?,
    val prompt: String?,
    val model: String?,
    val createdAt: Long,
)

/**
 * 相册：所有生成结果与手动保存的原图。
 *
 * 上限 [Constants.ALBUM_PAGE_SIZE] × 若干页，超出后从最旧的开始丢（连同图片文件），
 * 不然长期使用会无声吃掉几个 G。
 */
class AlbumStore(
    context: Context,
    private val imageStore: ImageStore,
    private val logger: Logger,
) {

    private val file = File(context.filesDir, FILE_NAME)

    private val _items = MutableStateFlow<List<AlbumItem>>(emptyList())
    val items: StateFlow<List<AlbumItem>> = _items.asStateFlow()

    fun load() {
        _items.value = JsonFile.readElements(file).mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            AlbumItem(
                id = obj.str("id"),
                imageName = obj.str("imageName"),
                taskType = obj.strOrNull("taskType"),
                prompt = obj.strOrNull("prompt"),
                model = obj.strOrNull("model"),
                createdAt = obj.longOr("createdAt"),
            ).takeIf { it.id.isNotBlank() && it.imageName.isNotBlank() }
        }.sortedByDescending { it.createdAt }
        logger.info(LogStage.STORE, "相册已加载", "count" to _items.value.size)
    }

    suspend fun add(
        imageName: String,
        taskType: String?,
        prompt: String? = null,
        model: String? = null,
    ): AlbumItem? {
        // 文件可能因为用户清缓存消失，这种条目不该进相册——点开是空白比没有更糟。
        if (!imageStore.exists(imageName)) {
            logger.warn(LogStage.STORE, "图片不存在，跳过入库", "name" to imageName)
            return null
        }

        val item = AlbumItem(
            id = "al_" + System.currentTimeMillis().toString(36) + (100..999).random(),
            imageName = imageName,
            taskType = taskType,
            prompt = prompt,
            model = model,
            createdAt = System.currentTimeMillis(),
        )
        _items.value = (listOf(item) + _items.value)
        evictIfNeeded()
        persist()
        logger.info(LogStage.STORE, "入库相册", "type" to (taskType ?: "-"), "total" to _items.value.size)
        return item
    }

    suspend fun delete(id: String) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        _items.value = _items.value.filterNot { it.id == id }
        imageStore.delete(item.imageName)
        persist()
    }

    suspend fun clearAll() {
        val names = _items.value.map { it.imageName }
        _items.value = emptyList()
        imageStore.deleteAll(names)
        persist()
    }

    private fun evictIfNeeded() {
        if (_items.value.size <= MAX_ITEMS) return
        val kept = _items.value.take(MAX_ITEMS)
        val dropped = _items.value.drop(MAX_ITEMS)
        _items.value = kept
        imageStore.deleteAll(dropped.map { it.imageName })
        logger.info(LogStage.STORE, "相册超出上限，已清理旧条目", "dropped" to dropped.size)
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        val elements = _items.value.map { item ->
            buildJsonObject {
                put("id", item.id)
                put("imageName", item.imageName)
                item.taskType?.let { put("taskType", it) }
                item.prompt?.let { put("prompt", it) }
                item.model?.let { put("model", it) }
                put("createdAt", item.createdAt)
            }
        }
        runCatching { JsonFile.writeElements(file, elements) }
            .onFailure { logger.warn(LogStage.STORE, "相册落盘失败", "err" to (it.message ?: "-")) }
    }

    private companion object {
        const val FILE_NAME = "album.json"

        /** 相册总量上限。按平均 1.5MB 算，最多约 600MB。 */
        const val MAX_ITEMS = Constants.ALBUM_PAGE_SIZE * 8
    }
}
