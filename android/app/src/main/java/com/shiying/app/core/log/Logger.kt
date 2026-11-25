package com.shiying.app.core.log

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 日志级别。默认 INFO，DEBUG 需在设置页手动开启。 */
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/**
 * 固定阶段枚举——不允许自由填写。
 * 排查时靠这个标签分组，比读流水账快得多。
 */
enum class LogStage {
    INPUT,    // 收到分享 / 粘贴 / 剪贴板
    RESOLVE,  // 链接抽取、短链跟随
    NET,      // HTTP 请求（状态码、体积、耗时）
    PARSE,    // JSON / HTML 结构解析
    IMAGE,    // 单张图探测、下载、尺寸
    HANDOFF,  // 选图 → 操作交接
    TASK,     // 生成任务生命周期
    AI,       // AI 请求与返回
    STORE,    // 入库、落盘、清理
    APP,      // 启动、崩溃等应用级事件
}

data class LogEntry(
    val timeMillis: Long,
    val level: LogLevel,
    val stage: LogStage,
    val message: String,
    val fields: Map<String, String> = emptyMap(),
)

/**
 * 轻量结构化日志。
 *
 * 设计取舍：
 * - 自己写而不引 Timber——需要「阶段 + 键值对」这种结构，Timber 的字符串模板反而绕。
 * - 落盘走单线程协程队列，主流程只做一次 Channel 投递，不会因为写文件卡住解析或生成。
 * - 内存里保留最近 [MAX_MEMORY] 条，供「解析日志」页直接渲染，不必每次读文件。
 */
class Logger(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<LogEntry>(Channel.UNLIMITED)

    private val _recent = MutableStateFlow<List<LogEntry>>(emptyList())
    val recent: StateFlow<List<LogEntry>> = _recent.asStateFlow()

    @Volatile
    var debugEnabled: Boolean = false

    private val dir: File
        get() = File(context.filesDir, "logs").apply { if (!exists()) mkdirs() }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd")

    init {
        scope.launch {
            for (entry in queue) {
                runCatching { appendToFile(entry) }
            }
        }
    }

    fun debug(stage: LogStage, message: String, vararg fields: Pair<String, Any?>) {
        if (debugEnabled) log(LogLevel.DEBUG, stage, message, fields)
    }

    fun info(stage: LogStage, message: String, vararg fields: Pair<String, Any?>) =
        log(LogLevel.INFO, stage, message, fields)

    fun warn(stage: LogStage, message: String, vararg fields: Pair<String, Any?>) =
        log(LogLevel.WARN, stage, message, fields)

    fun error(stage: LogStage, message: String, vararg fields: Pair<String, Any?>) =
        log(LogLevel.ERROR, stage, message, fields)

    fun error(stage: LogStage, message: String, throwable: Throwable, vararg fields: Pair<String, Any?>) {
        // vararg 在函数体内的类型是 Array<out Pair<...>>，协变数组不能直接和 Array<T> 相加，
        // 所以先拼成 List 再转回数组。
        val merged = buildList {
            addAll(fields)
            add("exception" to throwable.javaClass.simpleName)
            add("detail" to (throwable.message ?: "-"))
        }.toTypedArray()
        log(LogLevel.ERROR, stage, message, merged)
    }

    private fun log(level: LogLevel, stage: LogStage, message: String, fields: Array<out Pair<String, Any?>>) {
        val masked = fields.associate { (k, v) -> k to mask(k, v) }
        val entry = LogEntry(System.currentTimeMillis(), level, stage, message, masked)
        _recent.value = (_recent.value + entry).takeLast(MAX_MEMORY)
        queue.trySend(entry)
    }

    private fun appendToFile(entry: LogEntry) {
        val now = LocalDateTime.now()
        val file = File(dir, "shiying-${now.format(dateFmt)}.log")
        if (file.exists() && file.length() > MAX_FILE_BYTES) {
            rotate(file)
        }
        file.appendText(render(entry))
    }

    private fun rotate(file: File) {
        val rotated = File(file.parentFile, file.nameWithoutExtension + "-" + System.currentTimeMillis() + ".log")
        runCatching { file.renameTo(rotated) }
        pruneOldFiles()
    }

    /** 只保留最近 [MAX_FILES] 个日志文件，避免长期使用后吃掉存储。 */
    private fun pruneOldFiles() {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    private fun render(entry: LogEntry): String {
        val time = LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(entry.timeMillis),
            java.time.ZoneId.systemDefault()
        ).format(timeFmt)
        val stage = entry.stage.name.padEnd(7)
        val fieldText = if (entry.fields.isEmpty()) "" else
            entry.fields.entries.joinToString("  ") { "${it.key}=${it.value}" }
        return "$time [${entry.level.name.first()}$stage] ${entry.message}  $fieldText\n"
    }

    /**
     * 脱敏：token / cookie / key 这类凭据只留前 6 位。
     * 日志是给自己看的，不是给自己挖坑的。
     */
    private fun mask(key: String, value: Any?): String {
        val text = value?.toString() ?: return "-"
        val sensitive = listOf("token", "cookie", "sessionid", "csrf", "key", "secret")
        return if (sensitive.any { key.contains(it, ignoreCase = true) }) {
            if (text.length <= 6) "***" else text.take(6) + "***"
        } else {
            text
        }
    }

    /** 导出为纯文本，走系统分享面板。 */
    fun exportAll(): String = dir.listFiles()
        ?.sortedBy { it.lastModified() }
        ?.joinToString("\n") { runCatching { it.readText() }.getOrDefault("") }
        ?: ""

    fun clear() {
        _recent.value = emptyList()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    private companion object {
        const val MAX_MEMORY = 2000
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val MAX_FILES = 5
    }
}
