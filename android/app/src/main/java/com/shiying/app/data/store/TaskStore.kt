package com.shiying.app.data.store

import android.content.Context
import com.shiying.app.core.Constants
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** 任务类型。字符串值会落盘，改名要连历史数据一起迁移。 */
enum class TaskType(val key: String, val label: String) {
    FACESWAP("faceswap", "换脸"),
    REDRAW("redraw", "重绘"),
    /** 显示名从「拍一套」改成「配图」：它现在就只出生活配图，名字要跟作用对齐。 */
    SUITE("suite", "配图"),
    PERSON_CARD("personCard", "人物卡"),
    CUSTOM("custom", "自定义"),
    ;

    companion object {
        fun fromKey(key: String?): TaskType = entries.firstOrNull { it.key == key } ?: REDRAW
    }
}

enum class TaskStatus { RUNNING, DONE, FAILED }

/**
 * 一次生成任务。
 *
 * 进度只在内存里高频更新，落盘只发生在状态变化时——
 * 生成过程动辄几分钟、进度回调几十次，每次都写文件是给自己找卡顿。
 */
data class GenerateTask(
    val id: String,
    val type: TaskType,
    val status: TaskStatus,
    val progress: Int = 0,
    val statusText: String? = null,
    val resultNames: List<String> = emptyList(),
    val error: String? = null,
    val prompt: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val isActive: Boolean get() = status == TaskStatus.RUNNING
}

class TaskStore(
    context: Context,
    private val logger: Logger,
) {

    private val file = File(context.filesDir, FILE_NAME)

    /** 只用于启动清理这类一次性的后台落盘。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _tasks = MutableStateFlow<List<GenerateTask>>(emptyList())
    val tasks: StateFlow<List<GenerateTask>> = _tasks.asStateFlow()

    /**
     * 启动时加载，并顺手把上次遗留的「进行中」任务标成失败。
     *
     * 进程被杀时任务是跑不完的，但状态留在 RUNNING 会让界面永远转圈，
     * 也没法重新发起——启动时清理比事后让用户手动解锁靠谱。
     */
    fun load() {
        val loaded = JsonFile.readElements(file).mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            GenerateTask(
                id = obj.str("id"),
                type = TaskType.fromKey(obj.strOrNull("type")),
                status = runCatching { TaskStatus.valueOf(obj.str("status", "FAILED")) }
                    .getOrDefault(TaskStatus.FAILED),
                progress = obj.intOr("progress"),
                statusText = obj.strOrNull("statusText"),
                resultNames = obj.strList("resultNames"),
                error = obj.strOrNull("error"),
                prompt = obj.strOrNull("prompt"),
                createdAt = obj.longOr("createdAt"),
                updatedAt = obj.longOr("updatedAt"),
            ).takeIf { it.id.isNotBlank() }
        }.sortedByDescending { it.createdAt }

        val hadRunning = loaded.any { it.status == TaskStatus.RUNNING }
        val recovered = loaded.map {
            if (it.status == TaskStatus.RUNNING) {
                it.copy(status = TaskStatus.FAILED, error = "上次未完成（应用被关闭）", updatedAt = now())
            } else it
        }
        _tasks.value = recovered.take(Constants.TASK_MAX_KEEP)

        if (hadRunning) {
            // 落盘放到后台：启动路径上不该做 IO。
            scope.launch { runCatching { writeNow() } }
        }
        logger.info(LogStage.TASK, "任务列表已加载", "count" to _tasks.value.size)
    }

    fun byId(id: String): GenerateTask? = _tasks.value.firstOrNull { it.id == id }

    fun activeOf(type: TaskType): GenerateTask? =
        _tasks.value.firstOrNull { it.type == type && it.status == TaskStatus.RUNNING }

    suspend fun create(type: TaskType, prompt: String?): GenerateTask {
        val task = GenerateTask(
            id = "tk_" + System.currentTimeMillis().toString(36) + (100..999).random(),
            type = type,
            status = TaskStatus.RUNNING,
            progress = 0,
            statusText = "排队中…",
            prompt = prompt,
            createdAt = now(),
            updatedAt = now(),
        )
        _tasks.value = (listOf(task) + _tasks.value).take(Constants.TASK_MAX_KEEP)
        persist()
        logger.info(LogStage.TASK, "任务已创建", "type" to type.key, "id" to task.id)
        return task
    }

    /** 高频调用：只更新内存，不落盘。 */
    fun progress(id: String, percent: Int, statusText: String? = null) {
        _tasks.value = _tasks.value.map {
            if (it.id != id) it
            else it.copy(
                progress = percent.coerceIn(0, 100),
                statusText = statusText ?: it.statusText,
                updatedAt = now(),
            )
        }
    }

    /**
     * 标记完成。
     *
     * [note] 用于"部分成功"：配图是逐张生成、逐张保存的，3 张里坏了 1 张时
     * 前 2 张已经进相册了，如果这里报失败，用户会以为一张都没出。
     */
    suspend fun complete(id: String, resultNames: List<String>, note: String? = null) {
        update(id) {
            it.copy(
                status = TaskStatus.DONE,
                progress = 100,
                statusText = note ?: "完成",
                resultNames = resultNames,
                error = null,
                updatedAt = now(),
            )
        }
        logger.info(LogStage.TASK, "任务完成", "id" to id, "images" to resultNames.size)
    }

    suspend fun fail(id: String, message: String) {
        update(id) {
            it.copy(status = TaskStatus.FAILED, error = message, statusText = null, updatedAt = now())
        }
        logger.warn(LogStage.TASK, "任务失败", "id" to id, "reason" to message.take(120))
    }

    suspend fun remove(id: String) {
        _tasks.value = _tasks.value.filterNot { it.id == id }
        persist()
    }

    suspend fun clearFinished() {
        _tasks.value = _tasks.value.filter { it.status == TaskStatus.RUNNING }
        persist()
    }

    private suspend fun update(id: String, block: (GenerateTask) -> GenerateTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) block(it) else it }
        persist()
    }

    private suspend fun persist() = withContext(Dispatchers.IO) { writeNow() }

    private fun writeNow() {
        val elements = _tasks.value.map { task ->
            buildJsonObject {
                put("id", task.id)
                put("type", task.type.key)
                put("status", task.status.name)
                put("progress", task.progress)
                task.statusText?.let { put("statusText", it) }
                put("resultNames", jsonStringArray(task.resultNames))
                task.error?.let { put("error", it) }
                task.prompt?.let { put("prompt", it) }
                put("createdAt", task.createdAt)
                put("updatedAt", task.updatedAt)
            }
        }
        runCatching { JsonFile.writeElements(file, elements) }
            .onFailure { logger.warn(LogStage.TASK, "任务落盘失败", "err" to (it.message ?: "-")) }
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val FILE_NAME = "tasks.json"
    }
}
