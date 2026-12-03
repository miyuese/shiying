package com.shiying.app.core

import android.content.Context
import android.graphics.BitmapFactory
import com.shiying.app.data.ai.AnalyzeClient
import com.shiying.app.data.ai.GenerateClient
import com.shiying.app.data.ai.GenerateRequest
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
 * 一次操作的来源：这张底图是从哪来的。
 *
 * 两种来源：
 * - 帖子：带平台、原帖链接、第几张图，溯源能回到那一张
 * - 相册：图是之前生成好的成品，只有"相册"这一层；能反查到上游帖子就顺手带上链接
 *
 * 人物卡页内部的生成/重做没有来源，也就不该产生使用记录——那个动作跟任何帖子都没关系。
 */
data class Origin(
    /** 平台标识：XIAOHONGSHU / INSTAGRAM / ALBUM。 */
    val platform: String,
    val sourceUrl: String,
    val postId: String,
    val title: String? = null,
    val author: String? = null,
    val imageIndex: Int = 0,
    val imageUrl: String? = null,
) {
    companion object {
        /** 相册图当底图时的来源标识。 */
        const val PLATFORM_ALBUM = "ALBUM"
    }
}

/**
 * 一次工作台请求。
 *
 * [prompt] 的语义按 [type] 区分，不是所有类型都用它：
 * - [TaskType.REDRAW]：反推文本，就是新画面要画的内容；为空时 [TaskRunner] 会先反推一次
 * - [TaskType.CUSTOM]：用户自己写的词，为空直接报错，绝不偷偷去调反推
 * - 换脸 / 配图 / 人物卡：模板自足，这个字段被忽略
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
    /** 人脸身份参考。换脸 / 重绘 / 自定义按需带；配图不带（只出生活场景）。 */
    val face: FaceSource? = null,
    val prompt: String = "",
    val aspect: String = "3:4",
    /**
     * 配图张数（1~3）。
     *
     * 一次一张地发请求，所以这里只是"要做几次"，不是"一次出几张"——
     * 旧的 `suitePortrait` / `suiteScene` 两个字段合并成这一个，人像批已经下线。
     */
    val suiteCount: Int = 3,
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

    /** 上一批用过的生活切面。只为了"下一批换个角度"，不落盘。 */
    private var recentMoods: List<Prompts.SceneMood> = emptyList()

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
                platform = origin.platform,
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

    // ------------------------------------------------------------ 配图

    /**
     * 配图：N 张就发 N 次请求，每次都单独出一张。
     *
     * 旧实现是把 2~4 张塞进一张画布再切成单张，四宫格切完每张只剩 512×512——
     * 用户说的"画质偏低"根子在这里。改成逐张请求后，每张都是原生尺寸（按底图比例算），
     * 代价是耗时和调用费用按张数翻倍。
     *
     * 逐张保存、单张失败不整批作废：等了 3 分钟却因为第 3 张失败把前 2 张也丢掉，是最差的手感。
     */
    private suspend fun runSuite(taskId: String, request: WorkRequest) {
        val input = request.source ?: throw IllegalStateException("缺少底图")
        tasks.progress(taskId, 4, "读取底图…")
        val sourceBytes = resolve(input) ?: throw IllegalStateException("底图下载失败")

        // 输出比例跟着底图走，不再固定 3:4
        val (width, height) = imageSize(sourceBytes)
        val size = Constants.sizeForSource(width, height)
        val fallbackSize = Constants.officialSizeFor(width, height)

        val count = request.suiteCount.coerceIn(1, 3)
        val moods = Prompts.SceneMood.pickMany(count, recentMoods)
        recentMoods = moods
        logger.info(
            LogStage.AI, "配图开始",
            "count" to count, "size" to size,
            "moods" to moods.joinToString("/") { it.label },
        )

        val config = settings.current()
        val saved = mutableListOf<ByteArray>()
        val failures = mutableListOf<String>()

        moods.forEachIndexed { index, mood ->
            val from = 8 + (80 / count) * index
            tasks.progress(taskId, from, "生成配图 ${index + 1}/$count · ${mood.label}…")

            runCatching {
                generator.generate(
                    GenerateRequest(
                        // 配图模板自带画面指令，不收反推文本
                        prompt = "",
                        type = TaskType.SUITE,
                        source = listOf(sourceBytes),
                        // 不带人脸参考：带了人物卡的脸，静物画面里会冒出那个人
                        faces = emptyList(),
                        quality = config.quality,
                        suiteMood = mood,
                        sizeOverride = size,
                        fallbackSize = fallbackSize,
                    ),
                ) { percent, text ->
                    val mapped = from + ((80 / count) * percent / 100)
                    tasks.progress(taskId, mapped, text?.let { "配图 ${index + 1}/$count · ${mood.label} · $it" })
                }.images.firstOrNull()?.let { saved += it }
            }.onFailure {
                failures += it.message ?: "未知错误"
                logger.warn(
                    LogStage.AI, "配图单张失败",
                    "index" to index + 1, "reason" to (it.message ?: "-"),
                )
            }
        }

        if (saved.isEmpty()) throw IllegalStateException(failures.firstOrNull() ?: "配图生成失败")

        tasks.progress(taskId, 90, "保存结果…")
        saveResults(
            taskId, saved, TaskType.SUITE.key, null,
            note = if (failures.isEmpty()) null else "完成 ${saved.size}/$count 张",
        )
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

    private suspend fun saveResults(
        taskId: String,
        bytesList: List<ByteArray>,
        typeKey: String,
        prompt: String?,
        note: String? = null,
    ) {
        val names = mutableListOf<String>()
        bytesList.forEach { bytes ->
            val name = images.newName("gen", "jpg")
            images.saveBytes(bytes, name)
            album.add(name, typeKey, prompt)
            names += name
        }
        if (names.isEmpty()) throw IllegalStateException("生成结果为空")
        tasks.complete(taskId, names, note)
    }

    // ------------------------------------------------------------ 提示词

    /**
     * 哪些类型从外面拿提示词文本。
     *
     * 只有重绘（反推文本）和自定义（用户手写）两种。其余类型各有自足模板：
     * 换脸 = [Prompts.FACESWAP_TEMPLATE]、配图 = [Prompts.suiteScene]、人物卡 = 三视图模板。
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

    /**
     * 只读文件头拿宽高（`inJustDecodeBounds`），不解码整张图。
     *
     * 底图动辄 2MB，为了"知道它是几比几"解码一次像素纯属浪费；
     * 这个调用只解析头部，耗时在微秒级。读不出来返回 0，交给尺寸算法走兜底。
     */
    private fun imageSize(bytes: ByteArray): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth.coerceAtLeast(0) to options.outHeight.coerceAtLeast(0)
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
