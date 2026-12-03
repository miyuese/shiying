package com.shiying.app.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shiying.app.ShiYingApp
import com.shiying.app.core.Constants
import com.shiying.app.core.FaceSource
import com.shiying.app.core.ImageInput
import com.shiying.app.core.Origin
import com.shiying.app.core.Prompts
import com.shiying.app.core.WorkRequest
import com.shiying.app.core.log.LogStage
import com.shiying.app.data.image.ImageFetchException
import com.shiying.app.data.store.AlbumItem
import com.shiying.app.data.store.GenerateTask
import com.shiying.app.data.store.PersonCard
import com.shiying.app.data.store.TaskStatus
import com.shiying.app.data.store.TaskType
import com.shiying.app.data.store.UsageRecord
import com.shiying.app.data.store.UsageStatus
import com.shiying.app.resolve.ResolveFailure
import com.shiying.app.resolve.ResolvedImage
import com.shiying.app.resolve.ResolvedPost
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 页面级状态：首页 / 提取中 / 结果 / 失败。 */
sealed interface UiState {
    data object Idle : UiState
    data object Resolving : UiState
    data class Loaded(val post: ResolvedPost) : UiState
    data class Failed(val message: String) : UiState
}

enum class Tab { EXTRACT, ALBUM, CARDS, SETTINGS }

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as ShiYingApp).container
    private val logger = container.logger

    // ---------------------------------------------------------------- 导航

    var tab by mutableStateOf(Tab.EXTRACT)
        private set

    var showLogs by mutableStateOf(false)
        private set

    val cards: StateFlow<List<PersonCard>> = container.cards.cards
    val album: StateFlow<List<AlbumItem>> = container.album.items
    val tasks: StateFlow<List<GenerateTask>> = container.tasks.tasks
    val usageRecords: StateFlow<List<UsageRecord>> = container.usage.records
    val settingsFlow = container.settings.settings
    val logs: StateFlow<List<com.shiying.app.core.log.LogEntry>> = container.logger.recent

    // ---------------------------------------------------------------- 提取

    var input by mutableStateOf("")
        private set

    var state by mutableStateOf<UiState>(UiState.Idle)
        private set

    /** 全屏预览当前停在第几张；null 表示没在预览。 */
    var previewIndex by mutableStateOf<Int?>(null)
        private set

    // ---------------------------------------------------------------- 反推

    var analyzing by mutableStateOf(false)
        private set

    /** 反推结果，可直接编辑后再送去生成。 */
    var prompt by mutableStateOf("")
        private set

    var actionError by mutableStateOf<String?>(null)
        private set

    /** 一次性提示（已提交、已保存之类），显示完清掉。 */
    var banner by mutableStateOf<String?>(null)
        private set

    // ---------------------------------------------------------------- 操作面板

    /** 非 null 表示正在为这个操作选脸/选卡。 */
    var pickerType by mutableStateOf<TaskType?>(null)
        private set

    /**
     * 临时参考脸：相册里现挑的一张照片，不建卡也能换脸。
     *
     * 生命周期跟进程走——不走持久化，App 启动时按前缀清空（见 `AppContainer.bootstrap`）。
     * 选中后**不自动提交**：相册里点错一张太常见，自动提交等于白烧一次生成。
     */
    var tempFaceName by mutableStateOf<String?>(null)
        private set

    var suiteSheet by mutableStateOf(false)
        private set

    var customSheet by mutableStateOf(false)
        private set

    var customPrompt by mutableStateOf("")
        private set

    /** 换脸 / 重绘 / 自定义的生成画幅。 */
    var aspect by mutableStateOf("3:4")
        private set

    /**
     * 配图张数（1~3）。
     *
     * 一次请求只出一张，所以这个数字是"要发几次请求"，不是"一次出几张"。
     * 旧的「4 人像 / 2+2 / 4 配图」配比已经下线——配图只出生活场景。
     */
    var suiteCount by mutableStateOf(3)
        private set

    var downloading by mutableStateOf(false)
        private set

    // ---------------------------------------------------------------- 相册工作台

    /**
     * 相册里正在看的那张图。
     *
     * 存在 VM 而不是页面局部：任务提交后要顺手把预览关掉，页面局部状态管不到这件事。
     */
    var albumPreview by mutableStateOf<AlbumItem?>(null)
        private set

    /**
     * 非 null 表示这次操作拿相册图当底图。
     *
     * 与 [previewIndex] 互斥：一个来自帖子预览，一个来自相册，同一时刻只可能有一个。
     */
    var albumTarget by mutableStateOf<AlbumItem?>(null)
        private set

    /** 「再做一次」的动作选择面板。 */
    var albumActionSheet by mutableStateOf(false)
        private set

    /** 相册图的反推结果。与帖子预览的 [prompt] 分开存，避免两边的文本串味。 */
    var albumPrompt by mutableStateOf<String?>(null)
        private set

    var albumAnalyzing by mutableStateOf(false)
        private set

    // ---------------------------------------------------------------- 提取动作

    fun selectTab(next: Tab) {
        tab = next
        if (next != Tab.EXTRACT) {
            previewIndex = null
            actionError = null
        }
        if (next != Tab.ALBUM) closeAlbumPreview()
    }

    fun openLogs() {
        showLogs = true
    }

    fun closeLogs() {
        showLogs = false
    }

    fun updateInput(text: String) {
        input = text
    }

    fun clearBanner() {
        banner = null
    }

    /** 借用顶部 banner 显示一句一次性提示（复制成功之类）。 */
    fun showBanner(text: String) {
        banner = text
    }

    fun resolve() {
        val text = input.trim()
        if (text.isEmpty()) return
        if (state is UiState.Resolving) return

        state = UiState.Resolving
        actionError = null
        prompt = ""

        viewModelScope.launch {
            runCatching { container.postResolver.resolveText(text) }
                .onSuccess { post ->
                    state = if (post.isEmpty) UiState.Failed("这篇笔记里没有解析到图片") else UiState.Loaded(post)
                }
                .onFailure { state = UiState.Failed(describe(it)) }
        }
    }

    /** 分享进来的文本直接开跑，省掉一次粘贴。 */
    fun acceptShare(text: String) {
        tab = Tab.EXTRACT
        input = text
        resolve()
    }

    /**
     * 剪贴板里的链接。
     *
     * 小红书的自绘分享面板不列第三方 App（只认白名单），所以「分享到拾影」那条路对它无效。
     * 剪贴板是替代入口：用户点「复制链接」切回来，这里能自动发现。
     */
    fun acceptClipboard(text: String) {
        if (text.isBlank()) return
        if (state is UiState.Resolving) return
        if (state is UiState.Loaded) return
        input = text
        logger.info(LogStage.INPUT, "剪贴板命中链接", "len" to text.length)
        resolve()
    }

    fun openPreview(index: Int) {
        previewIndex = index
        actionError = null
    }

    /**
     * 预览页左右滑到另一张时同步当前索引。
     *
     * 不同步的话，「反推 / 保存这张」永远作用在最初点开的那张——滑到第三张点保存，
     * 落到相册里的是第一张。这种"看起来生效了、其实作用在别处"的错最难被发现。
     */
    fun syncPreviewPage(index: Int) {
        if (previewIndex != index) previewIndex = index
    }

    fun closePreview() {
        previewIndex = null
        actionError = null
    }

    /** 从结果页退回输入页。输入框清空，因为这篇已经看过了，留着只会挡住下一次粘贴。 */
    fun backToHome() {
        state = UiState.Idle
        input = ""
        prompt = ""
        previewIndex = null
        actionError = null
    }

    fun updatePrompt(text: String) {
        prompt = text
    }

    fun updateAspect(value: String) {
        aspect = value
    }

    fun updateSuiteCount(count: Int) {
        suiteCount = count.coerceIn(1, 3)
    }

    // ---------------------------------------------------------------- 反推

    /** 反推当前预览的这张图。换方案时也可以直接再点一次。 */
    fun analyzeCurrent(profileId: String? = null) {
        val index = previewIndex ?: return
        val post = (state as? UiState.Loaded)?.post ?: return
        val image = post.images.getOrNull(index) ?: return
        if (analyzing) return

        analyzing = true
        actionError = null
        prompt = ""

        viewModelScope.launch {
            val profile = if (profileId != null) Prompts.Profile.fromId(profileId)
            else container.settings.current().analyzeProfile
            if (profileId != null) container.settings.setProfile(profileId)

            val dataUrl = loadDataUrl(image)
            if (dataUrl == null) {
                analyzing = false
                actionError = "这张图下载不下来，换一张或稍后再试"
                return@launch
            }

            runCatching { container.analyzeClient.analyze(dataUrl, profile) }
                .onSuccess {
                    prompt = it
                    logger.info(LogStage.HANDOFF, "反推完成", "index" to index, "chars" to it.length)
                    // 反推没有中间状态，成功即定稿；失败不记——没产出可回看的东西
                    container.usage.record(
                        UsageRecord(
                            id = "",
                            createdAt = System.currentTimeMillis(),
                            platform = post.platform.name,
                            sourceUrl = post.sourceUrl,
                            postId = post.postId,
                            postTitle = post.title,
                            postAuthor = post.author,
                            imageIndex = index,
                            imageUrl = image.originalUrl,
                            action = UsageRecord.ACTION_ANALYZE,
                            faceKind = UsageRecord.FACE_NONE,
                            status = UsageStatus.DONE,
                            promptText = it,
                        ),
                    )
                }
                .onFailure { actionError = it.message ?: "反推失败" }
            analyzing = false
        }
    }

    private suspend fun loadDataUrl(image: ResolvedImage): String? {
        for (url in image.originalCandidates) {
            val dataUrl = runCatching { container.imageProcessor.toDataUrl(url) }.getOrNull()
            if (dataUrl != null) return dataUrl
            logger.warn(LogStage.IMAGE, "图片候选失败，换下一个源", "url" to url.take(90))
        }
        return null
    }

    // ---------------------------------------------------------------- 操作分派

    /**
     * 预览页选了一个操作。
     *
     * 这里的分派规则来自一个容易忽略的事实：从帖子里提来的照片大多是「场景侧」，
     * 缺的是「身份侧」。所以换脸、重绘都必须先要一张人物卡，而反推什么都不缺。
     */
    fun requestAction(type: TaskType) {
        actionError = null
        // 从相册发起时先把动作选择面板收掉，否则会和下面的操作面板叠两层
        if (albumActionSheet) albumActionSheet = false
        when (type) {
            TaskType.REDRAW, TaskType.FACESWAP -> pickerType = type
            // 配图不选脸也不选卡，直接开面板选张数
            TaskType.SUITE -> suiteSheet = true
            TaskType.CUSTOM -> {
                // 相册来的用相册反推文本；帖子来的用预览页那份，两边不混
                customPrompt = if (albumTarget != null) albumPrompt.orEmpty() else prompt
                customSheet = true
            }
            else -> Unit
        }
    }

    fun dismissPicker() {
        pickerType = null
    }

    fun dismissSuiteSheet() {
        suiteSheet = false
    }

    fun dismissCustomSheet() {
        customSheet = false
    }

    fun updateCustomPrompt(text: String) {
        customPrompt = text
        if (actionError != null) actionError = null
    }

    /**
     * 选定了参考脸 → 直接提交。
     *
     * 人物卡和临时照片走同一个入口，区别只在上游构造的是哪种 [FaceSource] ——
     * "点一张卡就开跑"和"上传照片再点用这张"共享同一条提交路径，不会出现两条逻辑漂移。
     */
    fun confirmWithFace(face: FaceSource) {
        val type = pickerType ?: return
        pickerType = null
        submit(type, face)
    }

    /**
     * 配图确认。
     *
     * 不收人脸参考了：配图只出生活场景，要出带人的照片走「换脸」
     * （底图定场景 + 人物卡定脸，一张一张来）。
     */
    fun confirmSuite() {
        suiteSheet = false
        submit(TaskType.SUITE, null)
    }

    /** 自定义确认。 */
    fun confirmCustom(face: FaceSource?) {
        if (customPrompt.isBlank()) {
            actionError = "提示词不能为空"
            return
        }
        customSheet = false
        submit(TaskType.CUSTOM, face)
    }

    // ---------------------------------------------------------------- 临时参考脸

    /**
     * 相册里挑了一张照片当参考脸。
     *
     * 只保留一张：新的一张进来就把上一张删掉，不积累。存 1600 长边，
     * 和人物卡源图同规格——它只喂模型，不需要原画质，省内存也省上传时间。
     */
    fun useTempFace(uri: Uri) {
        viewModelScope.launch {
            val name = saveUriAsImage(uri, Constants.FACE_TEMP_PREFIX)
            if (name == null) {
                actionError = "这张图读不出来，换一张试试"
                return@launch
            }
            tempFaceName?.let { container.images.delete(it) }
            tempFaceName = name
            actionError = null
            logger.info(LogStage.STORE, "临时参考脸已就绪")
        }
    }

    fun clearTempFace() {
        tempFaceName?.let { container.images.delete(it) }
        tempFaceName = null
    }

    /**
     * 把临时脸转成正式人物卡。
     *
     * 必须**换名**再建卡：临时脸带 `face_tmp` 前缀，下次启动会被清理扫走，
     * 直接拿原文件名建卡会得到一张图凭空消失的空壳卡（这种 bug 要等重开 App 才暴露）。
     */
    fun saveTempFaceAsCard(name: String? = null) {
        val temp = tempFaceName ?: return
        viewModelScope.launch {
            val bytes = container.images.read(temp)
            if (bytes == null) {
                banner = "这张图读不出来了，重新选一张"
                tempFaceName = null
                return@launch
            }
            val cardImage = container.images.newName("card_src", "jpg")
            container.images.saveBytes(bytes, cardImage)
            val card = container.cards.create(listOf(cardImage), name, skipGenerate = true)
            if (card == null) {
                container.images.delete(cardImage)
                banner = "人物卡最多 ${Constants.PERSON_CARD_MAX_COUNT} 张，先删几张"
                return@launch
            }
            banner = "已存为「${card.name}」，下次直接在卡里选"
        }
    }

    /**
     * 提交一次操作。底图有两个来源，分支只在这里：
     * - 相册成品：先用本地文件，来源记「相册」（能反查到原帖就顺手带上链接）
     * - 帖子预览：用远程候选地址，来源记平台 + 第几张
     */
    private fun submit(type: TaskType, face: FaceSource?) {
        albumTarget?.let { item ->
            submitFromAlbum(type, face, item)
            return
        }

        val index = previewIndex ?: return
        val post = (state as? UiState.Loaded)?.post ?: return
        val image = post.images.getOrNull(index) ?: return

        val request = WorkRequest(
            type = type,
            source = ImageInput.Remote(image.originalCandidates),
            face = face,
            // 只有重绘吃反推文本、自定义吃手写文本；换脸/拍一套/人物卡自带模板，
            // 这里就不把反推结果塞进去了，避免被误当成它们的提示词
            prompt = when (type) {
                TaskType.CUSTOM -> customPrompt
                TaskType.REDRAW -> prompt
                else -> ""
            },
            aspect = aspect,
            suiteCount = if (type == TaskType.SUITE) suiteCount else 1,
            // 来源只在这一刻是确定的：预览页知道帖子和第几张图
            origin = Origin(
                platform = post.platform.name,
                sourceUrl = post.sourceUrl,
                postId = post.postId,
                title = post.title,
                author = post.author,
                imageIndex = index,
                imageUrl = image.originalUrl,
            ),
        )

        launchTask(type, request, "index" to index)
    }

    /**
     * 相册成品 → 底图。
     *
     * 重绘从相册来会多花一次反推（相册图没有文本，[TaskRunner] 会顺手补一次），
     * 这是设计上的代价，不是遗漏：反推文本是重绘唯一的内容来源。
     */
    private fun submitFromAlbum(type: TaskType, face: FaceSource?, item: AlbumItem) {
        if (!container.images.exists(item.imageName)) {
            actionError = "这张图已经被相册清理了，换一张"
            return
        }

        val upstream = upstreamOf(item)
        val request = WorkRequest(
            type = type,
            source = ImageInput.Local(item.imageName),
            face = face,
            prompt = when (type) {
                TaskType.CUSTOM -> customPrompt
                TaskType.REDRAW -> albumPrompt.orEmpty()
                else -> ""
            },
            aspect = aspect,
            suiteCount = if (type == TaskType.SUITE) suiteCount else 1,
            origin = Origin(
                platform = Origin.PLATFORM_ALBUM,
                sourceUrl = upstream?.sourceUrl.orEmpty(),
                postId = "album:" + item.id,
                title = upstream?.postTitle,
                author = upstream?.postAuthor,
                imageIndex = 0,
            ),
        )

        launchTask(type, request, "album" to item.id)
    }

    private fun launchTask(type: TaskType, request: WorkRequest, vararg logFields: Pair<String, Any?>) {
        container.taskRunner.submit(request)
        logger.info(
            LogStage.HANDOFF, "已提交任务",
            "type" to type.key, *logFields,
            "face" to (request.face?.tag ?: "-"),
        )
        // 收尾统一在这里：无论从预览还是从相册发起，提交完都要回到相册等结果
        previewIndex = null
        albumTarget = null
        albumActionSheet = false
        albumPreview = null
        albumPrompt = null
        banner = "${type.label}已提交，完成后在相册里看"
        tab = Tab.ALBUM
    }

    // ---------------------------------------------------------------- 下载

    /** 下载当前预览这张的原图。 */
    fun downloadCurrent() {
        val index = previewIndex ?: return
        val post = (state as? UiState.Loaded)?.post ?: return
        val image = post.images.getOrNull(index) ?: return
        if (downloading) return

        downloading = true
        viewModelScope.launch {
            val ok = container.gallery.downloadToGallery(
                image.originalCandidates,
                "shiying_${post.postId.take(8)}_${index + 1}",
            )
            downloading = false
            banner = if (ok) "已保存到相册（Pictures/拾影）" else "下载失败，换个网络或稍后再试"
        }
    }

    /** 整篇原图全部保存。 */
    fun downloadAll() {
        val post = (state as? UiState.Loaded)?.post ?: return
        if (downloading) return

        downloading = true
        viewModelScope.launch {
            var ok = 0
            post.images.forEachIndexed { index, image ->
                val saved = container.gallery.downloadToGallery(
                    image.originalCandidates,
                    "shiying_${post.postId.take(8)}_${index + 1}",
                )
                if (saved) ok++
            }
            downloading = false
            banner = if (ok > 0) "已保存 $ok/${post.images.size} 张到相册" else "下载失败，稍后再试"
        }
    }

    // ---------------------------------------------------------------- 相册

    fun saveAlbumItemToGallery(item: AlbumItem) {
        val bytes = container.images.read(item.imageName) ?: return
        val ok = container.gallery.save(bytes, "shiying_${item.id}")
        banner = if (ok) "已保存到相册" else "保存失败"
    }

    fun deleteAlbumItem(id: String) {
        viewModelScope.launch { container.album.delete(id) }
    }

    // ---------------------------------------------------------------- 相册里接着做

    fun openAlbumPreview(item: AlbumItem) {
        albumPreview = item
        albumPrompt = null
        actionError = null
    }

    fun closeAlbumPreview() {
        albumPreview = null
        albumTarget = null
        albumActionSheet = false
        albumPrompt = null
        actionError = null
    }

    /**
     * 相册图 → 底图，弹出「再做一次」。
     *
     * 校验放在这里而不是提交时：图可能已经被相册淘汰（超上限会连文件一起删），
     * 让用户挑完操作才告诉他"图没了"很浪费。
     */
    fun openAlbumActions() {
        val item = albumPreview ?: return
        if (!container.images.exists(item.imageName)) {
            actionError = "这张图已经被相册清理了，换一张"
            return
        }
        albumTarget = item
        albumActionSheet = true
        actionError = null
    }

    fun dismissAlbumActions() {
        albumActionSheet = false
        albumTarget = null
    }

    /**
     * 相册图反推。
     *
     * 产出是一段文本，可以复制，也可以直接带去自定义当新画面的词。
     * 同样写一条使用记录——记的是"我对这张图做过什么"，相册也要有账。
     */
    fun analyzeAlbum() {
        val item = albumPreview ?: return
        if (albumAnalyzing) return

        albumAnalyzing = true
        albumPrompt = null
        actionError = null

        viewModelScope.launch {
            val dataUrl = container.images.dataUrlScaled(item.imageName)
            if (dataUrl == null) {
                albumAnalyzing = false
                actionError = "这张图读不出来了"
                return@launch
            }

            val profile = container.settings.current().analyzeProfile
            runCatching { container.analyzeClient.analyze(dataUrl, profile) }
                .onSuccess { text ->
                    albumPrompt = text
                    logger.info(LogStage.HANDOFF, "相册反推完成", "chars" to text.length)
                    container.usage.record(
                        UsageRecord(
                            id = "",
                            createdAt = System.currentTimeMillis(),
                            platform = Origin.PLATFORM_ALBUM,
                            sourceUrl = upstreamOf(item)?.sourceUrl.orEmpty(),
                            postId = "album:" + item.id,
                            imageIndex = 0,
                            action = UsageRecord.ACTION_ANALYZE,
                            faceKind = UsageRecord.FACE_NONE,
                            status = UsageStatus.DONE,
                            promptText = text,
                        ),
                    )
                }
                .onFailure { actionError = it.message ?: "反推失败" }
            albumAnalyzing = false
        }
    }

    /** 反推文本带去自定义面板继续改词。 */
    fun useAlbumPromptForCustom() {
        customPrompt = albumPrompt.orEmpty()
        albumActionSheet = false
        customSheet = true
    }

    /** 这张成品图上一次是从哪来的（用于记录里的「原帖」）。 */
    private fun upstreamOf(item: AlbumItem): UsageRecord? = container.usage.byResultName(item.imageName)

    // ---------------------------------------------------------------- 使用记录

    /** 相册图反查出处。查看器上显示「来自哪个帖子、用的哪张卡」。 */
    fun usageOf(imageName: String): UsageRecord? = container.usage.byResultName(imageName)

    fun clearUsage() {
        viewModelScope.launch {
            container.usage.clearAll()
            banner = "使用记录已清空"
        }
    }

    // ---------------------------------------------------------------- 人物卡

    /**
     * 从相册选图建卡。
     *
     * [importAsCard] = true 表示直接当作成品三视图卡导入，不触发生成——
     * 有些人手上已经有拼好的三视图，没必要再花钱重生成一次。
     * [name] 留空就用自动生成的名字（「人物卡 XXXX」）。
     */
    fun addCard(uris: List<Uri>, importAsCard: Boolean, name: String? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val names = uris.take(Constants.PERSON_CARD_MAX_SOURCES).mapNotNull { uri ->
                saveUriAsImage(uri)
            }
            if (names.isEmpty()) {
                banner = "这些图读不出来，换几张试试"
                return@launch
            }

            val card = container.cards.create(names, name, importAsCard)
            if (card == null) {
                banner = "人物卡最多 ${Constants.PERSON_CARD_MAX_COUNT} 张，先删几张"
                return@launch
            }
            if (!importAsCard) {
                container.taskRunner.submit(
                    WorkRequest(type = TaskType.PERSON_CARD, source = null, targetCardId = card.id),
                )
                banner = "人物卡已创建，正在生成三视图…"
            } else {
                banner = "人物卡已导入"
            }
        }
    }

    /**
     * 相册 Uri → 本地文件。`prefix` 决定这份图归谁：人物卡源图用 `card_src`，
     * 临时参考脸用 [Constants.FACE_TEMP_PREFIX]（会在下次启动被清理）。
     */
    private fun saveUriAsImage(uri: Uri, prefix: String = "card_src"): String? {
        val resolver = getApplication<Application>().contentResolver
        val bytes = runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null

        val name = container.images.newName(prefix, "jpg")
        // 源图不需要原画质：它只作为生成参考，长边 1600 已经足够，还能省内存与上传时间
        val bitmap = decodeBytes(bytes, SOURCE_MAX_EDGE) ?: return null
        container.images.saveBitmap(bitmap, name, SOURCE_MAX_EDGE)
        bitmap.recycle()
        return name
    }

    private fun decodeBytes(bytes: ByteArray, maxEdge: Int): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxEdge) sample *= 2
        return BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    fun regenerateCard(cardId: String) {
        container.taskRunner.submit(
            WorkRequest(type = TaskType.PERSON_CARD, source = null, targetCardId = cardId),
        )
        banner = "正在重新生成三视图…"
    }

    fun setDefaultCard(id: String) {
        viewModelScope.launch { container.cards.setDefault(id) }
    }

    fun renameCard(id: String, name: String) {
        viewModelScope.launch { container.cards.rename(id, name) }
    }

    fun deleteCard(id: String) {
        viewModelScope.launch { container.cards.delete(id) }
    }

    // ---------------------------------------------------------------- 任务

    fun clearFinishedTasks() {
        viewModelScope.launch { container.tasks.clearFinished() }
    }

    /** 供 UI 直接把本地图片交给 Coil。 */
    fun imageFile(name: String): java.io.File? = container.images.file(name)

    fun storageUsedText(): String {
        val bytes = container.images.usedBytes()
        return when {
            bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1073741824.0)
            bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / 1048576.0)
            else -> "${bytes / 1024} KB"
        }
    }

    fun activeTasks(): List<GenerateTask> =
        tasks.value.filter { it.status == TaskStatus.RUNNING }

    // ---------------------------------------------------------------- 设置

    fun saveAnalyzeConfig(baseUrl: String, apiKey: String, model: String) {
        viewModelScope.launch {
            container.settings.setAnalyzeBaseUrl(baseUrl)
            container.settings.setAnalyzeApiKey(apiKey)
            container.settings.setAnalyzeModel(model)
            banner = "反推接口已保存"
        }
    }

    fun saveImageConfig(baseUrl: String, apiKey: String, model: String) {
        viewModelScope.launch {
            container.settings.setImageBaseUrl(baseUrl)
            container.settings.setImageApiKey(apiKey)
            container.settings.setImageModel(model)
            banner = "生图接口已保存"
        }
    }

    fun copyImageConfigToAnalyze() {
        viewModelScope.launch {
            container.settings.copyImageToAnalyze()
            banner = "已把生图接口复制到反推"
        }
    }

    fun setProfile(id: String) {
        viewModelScope.launch { container.settings.setProfile(id) }
    }

    fun setQuality(value: String) {
        viewModelScope.launch { container.settings.setQuality(value) }
    }

    fun setDebugLog(enabled: Boolean) {
        viewModelScope.launch {
            container.settings.setDebugLog(enabled)
            logger.debugEnabled = enabled
        }
    }

    fun clearLogs() {
        container.logger.clear()
        banner = "日志已清空"
    }

    /** 把异常翻译成用户能行动的提示，而不是把 stacktrace 甩到脸上。 */
    private fun describe(error: Throwable): String = when (error) {
        is ResolveFailure -> error.message ?: "解析失败"
        is ImageFetchException -> error.message ?: "图片下载失败"
        else -> error.message ?: "出了点问题，稍后再试"
    }

    private companion object {
        const val SOURCE_MAX_EDGE = 1600
    }
}
