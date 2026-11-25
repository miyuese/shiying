package com.shiying.app.core

import android.content.Context
import com.shiying.app.data.ai.AnalyzeClient
import com.shiying.app.data.ai.GenerateClient
import com.shiying.app.data.ai.GenerateRequest
import com.shiying.app.data.ai.SuiteKind
import com.shiying.app.data.image.GridSplitter
import com.shiying.app.data.image.ImageProcessor
import com.shiying.app.data.settings.SettingsRepository
import com.shiying.app.data.store.AlbumStore
import com.shiying.app.data.store.ImageStore
import com.shiying.app.data.store.PersonCardStore
import com.shiying.app.data.store.TaskStore
import com.shiying.app.data.store.TaskType
import com.shiying.app.data.store.UsageRecord
import com.shiying.app.data.store.UsageStatus
import com.shiying.app.data.store.UsageStore
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import com.shiying.app.resolve.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/** 输入图来源：网络候选地址，或本地已落盘的文件名。 */
sealed interface ImageInput {
    data class Remote(val candidates: List<String>) : ImageInput
    data class Local(val name: String) : ImageInput
}

/**
 * 人脸身份的来源。
 *
 * 换脸 / 重绘 / 自定义都要一张"脸"，这张脸可以从两个地方来：
 * - [Card]：人物卡（成品三视图多角度、稳定，长期用法）
 * - [Photo]：相册里临时挑的一张照片（不建卡，用完即弃）
 *
 * 为什么抽成 sealed 而不是在 [WorkRequest] 里再加一个 `faceName` 字段：
 * 两个可空字段靠注释"二选一"是约束不住的，而这个项目已经因为
 * 「prompt 被多个类型共用」整单失败过一次，同形状的坑不再挖第二遍。
 *
 * 对下游没有额外成本——[GenerateRequest.faces] 本来就是 `List<ByteArray>`，
 * 它不关心这张脸是卡还是照片。
 */
sealed interface FaceSource {
    data class Card(val id: String) : FaceSource

    /** 已落盘的本地文件名（临时参考脸）。 */
    data class Photo(val name: String) : FaceSource

    /** 日志/错误提示用的简短标识，不要塞进请求。 */
    val tag: String
        get() = when (this) {
            is Card -> "card:$id"
            is Photo -> "photo"
        }
}

/**
 * 一次操作的来源：这个请求是从哪个帖子的第几张图发起的。
 *
 * 只在「解析 → 预览 → 操作」这条链路上有值，人物卡页内部的生成/重做没有来源，
 * 也就不该产生使用记录——那个动作跟任何帖子都没关系。
 */
data class Origin(
    val platform: Platform,
    val sourceUrl: String,
    val postId: String,
    val title: String? = null,
    val author: String? = null,
    val imageIndex: Int = 0,
    val imageUrl: String? = null,
)

/**
 * 一次工作台请求。
 *
 * [prompt] 的语义按 [type] 区分，不是所有类型都用它：
 * - [TaskType.REDRAW]：反推文本，就是新画面要画的内容；为空时 [TaskRunner] 会先反推一次
 * - [TaskType.CUSTOM]：用户自己写的词，为空直接报错，绝不偷偷去调反推
 * - 换脸 / 拍一套 / 人物卡：模板自足，这个字段被忽略
 *   （换脸曾因共用「空了就反推」的规则，被拖进一次无谓的反推调用而整单失败）
 */
data class WorkRequest(
    val type: TaskType,
    val source: ImageInput?,
    /**
     * 人物卡任务的操作对象（生成 / 重做三视图）。只被 [TaskType.PERSON_CARD] 读。
     * 与 [face] 是两个语义：这是"要动的卡"，那是"要用谁的脸"，同时存在也不会打架。
     */
    val targetCardId: String? = null,
    /** 人脸身份参考。换脸 / 重绘 / 自定义 / 拍一套按需带。 */
    val face: FaceSource? = null,
    val prompt: String = "",
    val aspect: String = "3:4",
    val suitePortrait: Int = 4,
    val suiteScene: Int = 0,
    /** 帖子来源。非空时这次操作会留下一条使用记录。 */
    val origin: Origin? = null,
)

/**
 * 任务执行器。
 *
 * 为什么所有任务串行（[lock]）：中转站对并发不友好，同时发两条大概率一起超时；
 * 而且多任务并行时手机发热和内存压力都会顶上来。串行慢一点，但成功率高得多。
 */
class TaskRunner(
    private val context: Context,
    private val tasks: TaskStore,
    private val album: AlbumStore,
    private val images: ImageStore,
    private val cards: PersonCardStore,
    private val usage: UsageStore,
    private val generator: GenerateClient,
    private val analyzeClient: AnalyzeClient,
    private val processor: ImageProcessor,
    private val settings: SettingsRepository,
    private val logger: Logger,
) {

    private val lock = Mutex()
    private val active = AtomicInteger(0)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 提交即返回。真正的执行在后台协程里，界面靠 [TaskStore] 订阅进度。 */
    fun submit(request: WorkRequest) {
        raiseActive()
        appScope.launch {
            var taskId: String? = null
            var usageId: String? = null
            try {
                val prompt = promptText(request)
                val task = tasks.create(request.type, prompt.ifBlank { null })
                taskId = task.id
                usageId = startUsage(request)
                lock.withLock { run(task.id, request) }
                usageId?.let { id ->
                    usage.finish(id, tasks.byId(task.id)?.resultNames ?: emptyList())
                }
            } catch (e: Exception) {
                val message = e.message ?: "生成失败"
                logger.error(LogStage.TASK, "任务失败", e, "type" to request.type.key)
                taskId?.let { tasks.fail(it, message) }
                usageId?.let { usage.fail(it, message) }
            } finally {
                dropActive()
            }
        }
    }

    /**
     * 落一条使用记录。没有来源（人物卡页内部操作）就不记。
     *
     * 在任务真正开跑之前写，因为此刻「哪个帖子的第几张图 + 用哪张卡」已经确定；
     * 等成功再写的话，一次失败的尝试就凭空消失了，而失败本身也是行为历史。
     */
    private suspend fun startUsage(request: WorkRequest): String? {
        val origin = request.origin ?: return null
        val face = request.face
        val card = (face as? FaceSource.Card)?.let { cards.byId(it.id) }

        return usage.start(
            UsageRecord(
                id = "",
                createdAt = System.currentTimeMillis(),
                platform = origin.platform.name,
                sourceUrl = origin.sourceUrl,
                postId = origin.postId,
                postTitle = origin.title,
                postAuthor = origin.author,
                imageIndex = origin.imageIndex,
                imageUrl = origin.imageUrl,
                action = request.type.key,
                faceKind = when (face) {
                    is FaceSource.Card -> UsageRecord.FACE_CARD
                    is FaceSource.Photo -> UsageRecord.FACE_PHOTO
                    null -> UsageRecord.FACE_NONE
                },
                // 卡名存快照：改名或删卡都不该让历史记录改口
                cardId = card?.id,
                cardName = card?.name,
                status = UsageStatus.RUNNING,
                promptText = promptText(request).ifBlank { null },
            ),
        )
    }

    private suspend fun run(taskId: String, request: WorkRequest) {
        when (request.type) {
            TaskType.SUITE -> runSuite(taskId, request)
            TaskType.PERSON_CARD -> runPersonCard(taskId, request)
            else -> runSingle(taskId, request)
        }
    }

    // ------------------------------------------------------------ 换脸 / 重绘 / 自定义

    private suspend fun runSingle(taskId: String, request: WorkRequest) {
        val input = request.source ?: throw IllegalStateException("缺少底图")
        tasks.progress(taskId, 8, "读取底图…")

        val sourceBytes = resolve(input) ?: throw IllegalStateException("底图下载失败，换一张或稍后再试")

        val faces = faceOf(request.face)

        if (request.type == TaskType.FACESWAP && faces.isEmpty()) {
            throw IllegalStateException(
                if (request.face == null) "换脸需要一张参考脸：上传一张照片，或选一张人物卡"
                else "这张参考脸读不出来了，换一张试试",
            )
        }

        // 先校验再花钱：反推是一次真实的模型调用，不该在参数不合法时白跑一遍
        val prompt = when (request.type) {
            // 模板自足，反推文本一律不进请求（哪怕用户先前手动反推过，与 PC 端一致）
            TaskType.FACESWAP -> ""

            // 唯一依赖反推的类型：没反推过就顺手补一次
            TaskType.REDRAW -> promptText(request).ifBlank {
                tasks.progress(taskId, 14, "反推提示词…")
                analyzeSource(input, sourceBytes)
            }

            TaskType.CUSTOM -> promptText(request).ifBlank {
                throw IllegalStateException("自定义提示词为空，先写一句想要的画面")
            }

            else -> ""
        }

        val config = settings.current()
        val result = generator.generate(
            GenerateRequest(
                prompt = prompt,
                type = request.type,
                source = listOf(sourceBytes),
                faces = faces,
                aspectRatio = request.aspect,
                quality = config.quality,
            ),
        ) { percent, text ->
            tasks.progress(taskId, (15 + percent * 0.75).toInt(), text)
        }

        saveResults(taskId, result.images, request.type.key, prompt.ifBlank { null })
    }

    // ------------------------------------------------------------ 拍一套

    private suspend fun runSuite(taskId: String, request: WorkRequest) {
        val input = request.source ?: throw IllegalStateException("缺少底图")
        tasks.progress(taskId, 6, "读取底图…")
        val sourceBytes = resolve(input) ?: throw IllegalStateException("底图下载失败")

        val faces = faceOf(request.face)

        val config = settings.current()
        val hiQuality = config.quality == "2K" || config.quality == "4K"

        val batches = buildList {
            if (request.suitePortrait > 0) add(SuiteKind.PORTRAIT to request.suitePortrait)
            if (request.suiteScene > 0) add(SuiteKind.SCENE to request.suiteScene)
        }.ifEmpty { listOf(SuiteKind.PORTRAIT to 4) }

        val merged = mutableListOf<ByteArray>()
        batches.forEachIndexed { index, (kind, count) ->
            val from = 10 + (70 / batches.size) * index
            val label = if (kind == SuiteKind.PORTRAIT) "人像" else "配图"
            tasks.progress(taskId, from, "生成$label（${index + 1}/${batches.size}）…")

            val result = generator.generate(
                GenerateRequest(
                    // 拍一套的提示词是 suitePortrait/suiteScene 两套模板，跟反推文本无关
                    prompt = "",
                    type = TaskType.SUITE,
                    source = listOf(sourceBytes),
                    // 配图批不带人脸参考：带了静物格里会冒出那个人
                    faces = if (kind == SuiteKind.SCENE) emptyList() else faces,
                    aspectRatio = Constants.suiteAspect(count),
                    quality = config.quality,
                    suiteBatch = kind,
                    suiteCount = count,
                    sizeOverride = if (hiQuality) null else Constants.suiteSize(count),
                ),
            ) { percent, text ->
                val mapped = from + ((70 / batches.size) * percent / 100)
                tasks.progress(taskId, mapped, text?.let { "$label ${index + 1}/${batches.size} · $it" })
            }

            // 一张拼图 → 切成 count 张（1 张不切、2 张左右、4 张四宫格）
            result.images.forEach { merged += GridSplitter.split(it, count) }
        }

        tasks.progress(taskId, 88, "保存结果…")
        saveResults(taskId, merged, TaskType.SUITE.key, null)
    }

    // ------------------------------------------------------------ 人物卡三视图

    private suspend fun runPersonCard(taskId: String, request: WorkRequest) {
        val card = cards.byId(request.targetCardId) ?: throw IllegalStateException("人物卡不存在")
        val sources = card.imageNames.take(card.sourceCount.coerceAtLeast(1))
            .mapNotNull { images.read(it) }
        if (sources.isEmpty()) throw IllegalStateException("人物卡没有可用的源图")

        tasks.progress(taskId, 10, "上传源图…")
        val config = settings.current()

        val result = generator.generate(
            GenerateRequest(
                prompt = "",
                type = TaskType.PERSON_CARD,
                source = sources,
                faces = emptyList(),
                aspectRatio = Constants.PERSON_CARD_ASPECT,
                quality = config.quality,
            ),
        ) { percent, text ->
            tasks.progress(taskId, (10 + percent * 0.8).toInt(), text)
        }

        val first = result.images.firstOrNull() ?: throw IllegalStateException("人物卡生成返回为空")
        val name = images.newName("card", "jpg")
        images.saveBytes(first, name)
        cards.attachCardImage(card.id, name)
        tasks.complete(taskId, listOf(name))
    }

    // ------------------------------------------------------------ 落盘

    private suspend fun saveResults(taskId: String, bytesList: List<ByteArray>, typeKey: String, prompt: String?) {
        val names = mutableListOf<String>()
        bytesList.forEach { bytes ->
            val name = images.newName("gen", "jpg")
            images.saveBytes(bytes, name)
            album.add(name, typeKey, prompt)
            names += name
        }
        if (names.isEmpty()) throw IllegalStateException("生成结果为空")
        tasks.complete(taskId, names)
    }

    // ------------------------------------------------------------ 提示词

    /**
     * 哪些类型从外面拿提示词文本。
     *
     * 只有重绘（反推文本）和自定义（用户手写）两种。其余类型各有自足模板：
     * 换脸 = [Prompts.FACESWAP_TEMPLATE]、拍一套 = 人像/配图模板、人物卡 = 三视图模板。
     * 在入口处统一收敛成空串，免得某条调用路径漏改又把旧文本带进模板里。
     */
    private fun promptText(request: WorkRequest): String = when (request.type) {
        TaskType.REDRAW, TaskType.CUSTOM -> request.prompt.trim()
        else -> ""
    }

    // ------------------------------------------------------------ 取图

    /**
     * 人脸身份参考图 → 字节。
     *
     * - 卡：取成品三视图；没生成出来就退回最后一张源图（`coverName` 已处理这层回退）
     * - 临时照片：直接读文件
     *
     * 两种来源各返回 1 张。临时照片恒为单张是刻意的：中转站对多图更容易报 400，
     * 而"多角度更准"这件事本来就该交给人物卡，不该让临时入口也背这个复杂度。
     */
    private fun faceOf(face: FaceSource?): List<ByteArray> {
        val name = when (face) {
            null -> return emptyList()
            is FaceSource.Card -> cards.byId(face.id)?.coverName
            is FaceSource.Photo -> face.name
        } ?: return emptyList()
        val bytes = images.read(name) ?: return emptyList()
        return listOf(bytes)
    }

    private suspend fun resolve(input: ImageInput): ByteArray? = when (input) {
        is ImageInput.Local -> images.read(input.name)
        is ImageInput.Remote -> {
            var found: ByteArray? = null
            for (url in input.candidates) {
                found = processor.fetchForAi(url)
                if (found != null) break
                logger.warn(LogStage.IMAGE, "候选图源失败", "url" to url.take(80))
            }
            found
        }
    }

    /** 反推一张图。远程图先在本地转 dataUrl，本地图直接读。 */
    private suspend fun analyzeSource(input: ImageInput, bytes: ByteArray): String {
        val dataUrl = when (input) {
            is ImageInput.Local -> images.dataUrl(input.name)
            is ImageInput.Remote -> input.candidates.firstNotNullOfOrNull { url ->
                runCatching { processor.toDataUrl(url) }.getOrNull()
            }
        } ?: throw IllegalStateException("图片读取失败，无法反推")

        return analyzeClient.analyze(dataUrl, settings.current().analyzeProfile)
    }

    // ------------------------------------------------------------ 前台服务保活

    private fun raiseActive() {
        if (active.incrementAndGet() == 1) TaskService.start(context)
    }

    private fun dropActive() {
        if (active.decrementAndGet() == 0) TaskService.stop(context)
    }
}
