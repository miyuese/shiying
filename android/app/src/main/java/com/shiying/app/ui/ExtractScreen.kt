package com.shiying.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.shiying.app.core.Constants
import com.shiying.app.core.FaceSource
import com.shiying.app.core.Prompts
import com.shiying.app.data.store.TaskType
import com.shiying.app.resolve.ResolvedPost
import com.shiying.app.ui.theme.Ink

/**
 * 提取页。三种形态：输入、解析中、结果。
 *
 * 结果页的交互原则：点缩略图先看大图，再决定这张图干什么用。
 * 一篇笔记十几二十张图，缩略图上分不出「哪张构图好」——
 * 多花一步看清大图，比选错了再返工划算。
 */
@Composable
fun ExtractScreen(vm: AppViewModel) {
    when (val state = vm.state) {
        is UiState.Loaded -> ExtractResult(vm = vm, post = state.post)
        else -> ExtractHome(vm = vm, state = state)
    }
}

// ---------------------------------------------------------------- 首页

@Composable
private fun ExtractHome(vm: AppViewModel, state: UiState) {
    val resolving = state is UiState.Resolving
    val active = vm.activeTasks()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Text("拾影", style = MaterialTheme.typography.displaySmall, color = Ink.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "粘贴小红书或 Instagram 的帖子链接",
            style = MaterialTheme.typography.bodyMedium,
            color = Ink.TextSecondary,
        )

        Spacer(Modifier.height(26.dp))

        OutlinedTextField(
            value = vm.input,
            onValueChange = vm::updateInput,
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp),
            placeholder = {
                Text(
                    "也可以在 App 里点「分享 → 拾影」",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.TextTertiary,
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Ink.Surface,
                unfocusedContainerColor = Ink.Surface,
                focusedBorderColor = Ink.Blue.copy(alpha = 0.7f),
                unfocusedBorderColor = Ink.Line,
                cursorColor = Ink.Blue,
                focusedTextColor = Ink.TextPrimary,
                unfocusedTextColor = Ink.TextPrimary,
            ),
        )

        Spacer(Modifier.height(14.dp))

        PrimaryButton(
            text = "提取图片",
            onClick = vm::resolve,
            enabled = vm.input.isNotBlank(),
            loading = resolving,
            loadingText = "提取中…",
        )

        if (state is UiState.Failed) {
            Spacer(Modifier.height(14.dp))
            InlineError(state.message)
            Spacer(Modifier.height(6.dp))
            Text(
                "排查提示：设置 → 解析日志，能看到具体卡在网络还是解析这一步。",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (active.isNotEmpty()) {
            Spacer(Modifier.height(26.dp))
            SectionTitle("进行中")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                active.forEach { task -> TaskStrip(task.type.label, task.progress, task.statusText) }
            }
        }
    }
}

@Composable
private fun TaskStrip(title: String, percent: Int, status: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Ink.Surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ink.TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                status ?: "$percent%",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
            )
        }
        ThinProgress(percent)
    }
}

// ---------------------------------------------------------------- 结果

@Composable
private fun ExtractResult(vm: AppViewModel, post: ResolvedPost) {
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "${post.images.size} 张图",
            subtitle = listOfNotNull(post.platform.label, post.author).joinToString(" · "),
            onBack = vm::backToHome,
            action = {
                TextButton(onClick = vm::downloadAll, enabled = !vm.downloading) {
                    Text(
                        if (vm.downloading) "保存中…" else "全部保存",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.Blue,
                    )
                }
            },
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(post.images) { index, image ->
                AsyncImage(
                    model = image.displayUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .aspectRatio(0.75f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Ink.SurfaceHigh)
                        .clickable { vm.openPreview(index) },
                )
            }
        }
    }

    vm.previewIndex?.let { index ->
        PreviewOverlay(vm = vm, post = post, startIndex = index)
    }
}

// ---------------------------------------------------------------- 全屏预览 + 操作

@Composable
private fun PreviewOverlay(vm: AppViewModel, post: ResolvedPost, startIndex: Int) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = startIndex) { post.images.size }

    // 图片选择器注册在预览页这一层，不放到底部面板内部：面板是独立 Dialog 窗口，
    // 把 launcher 放进随开关销毁的组合里，等于给自己挖一个"偶尔点上传没反应"的坑
    val facePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(vm::useTempFace) }
    val pickFacePhoto = {
        facePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // 返回键先关预览，而不是直接退出 App——全屏看图时这是最容易踩错的一步
    androidx.activity.compose.BackHandler { vm.closePreview() }

    LaunchedEffect(startIndex) {
        if (pagerState.currentPage != startIndex) pagerState.scrollToPage(startIndex)
    }

    Box(modifier = Modifier.fillMaxSize().background(Ink.Base)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 18.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = vm::closePreview),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 17.sp, color = Ink.TextSecondary)
                }
                Spacer(Modifier.weight(1f))
                MicroLabel("${pagerState.currentPage + 1} / ${post.images.size}")
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = post.images[page].displayUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(14.dp)),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                    .background(Ink.Surface)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ActionRow(vm = vm, hasPrompt = vm.prompt.isNotBlank())

                when {
                    vm.analyzing -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Ink.Blue,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("反推中…", style = MaterialTheme.typography.bodySmall, color = Ink.TextSecondary)
                    }

                    vm.prompt.isNotBlank() -> PromptPanel(
                        prompt = vm.prompt,
                        onPromptChange = vm::updatePrompt,
                        onCopy = { copyToClipboard(context, vm.prompt) },
                        onUseForCustom = {
                            vm.updateCustomPrompt(vm.prompt)
                            vm.requestAction(TaskType.CUSTOM)
                        },
                    )
                }

                vm.actionError?.let { InlineError(it) }
            }
        }
    }

    // 三个操作面板
    vm.pickerType?.let { type ->
        CardPickerSheet(vm = vm, type = type, onPickFace = pickFacePhoto)
    }
    if (vm.suiteSheet) SuiteSheet(vm = vm)
    if (vm.customSheet) CustomSheet(vm = vm, onPickFace = pickFacePhoto)
}

/** 一排操作。横向可滚，不折行——折行会让底部面板忽高忽低。 */
@Composable
private fun ActionRow(vm: AppViewModel, hasPrompt: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ActionPill("反推", primary = !hasPrompt) { vm.analyzeCurrent() }
        ActionPill("重绘") { vm.requestAction(TaskType.REDRAW) }
        ActionPill("换脸") { vm.requestAction(TaskType.FACESWAP) }
        ActionPill("拍一套") { vm.requestAction(TaskType.SUITE) }
        ActionPill("自定义") { vm.requestAction(TaskType.CUSTOM) }
        ActionPill("存原图") { vm.downloadCurrent() }
    }
}

@Composable
private fun ActionPill(text: String, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (primary) Ink.Blue else Ink.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (primary) Color.White else Ink.TextPrimary,
        )
    }
}

@Composable
private fun PromptPanel(
    prompt: String,
    onPromptChange: (String) -> Unit,
    onCopy: () -> Unit,
    onUseForCustom: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel("反推结果")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCopy) {
                Text("复制", style = MaterialTheme.typography.bodySmall, color = Ink.Blue)
            }
            TextButton(onClick = onUseForCustom) {
                Text("改词生成", style = MaterialTheme.typography.bodySmall, color = Ink.Blue)
            }
        }
        OutlinedTextField(
            value = prompt,
            onValueChange = onPromptChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 190.dp),
            textStyle = MaterialTheme.typography.bodySmall,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Ink.SurfaceHigh,
                unfocusedContainerColor = Ink.SurfaceHigh,
                focusedBorderColor = Ink.Blue.copy(alpha = 0.5f),
                unfocusedBorderColor = Color.Transparent,
                cursorColor = Ink.Blue,
                focusedTextColor = Ink.TextPrimary,
                unfocusedTextColor = Ink.TextPrimary,
            ),
        )
    }
}

// ---------------------------------------------------------------- 人物卡选择

@Composable
private fun CardPickerSheet(vm: AppViewModel, type: TaskType, onPickFace: () -> Unit) {
    val cards = vm.cards.value

    BottomSheet(onDismiss = vm::dismissPicker) {
        Text(
            if (type == TaskType.FACESWAP) "用谁的脸" else "用谁的构图",
            style = MaterialTheme.typography.titleLarge,
            color = Ink.TextPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (type == TaskType.FACESWAP)
                "这张图负责场景、姿势和光线，脸从下面的参考来。"
            else
                "这张图只当构图参考，最终是一张全新的图，人用下面的参考脸。",
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextSecondary,
        )
        Spacer(Modifier.height(14.dp))

        // 没有人物卡也能换脸：现挑一张照片即可，不建卡、不留档
        TempFaceBlock(
            vm = vm,
            onPick = onPickFace,
            onUse = { name -> vm.confirmWithFace(FaceSource.Photo(name)) },
        )

        if (cards.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "建人物卡可以放多角度参考，脸更稳，但不是必须的。",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
            )
            Spacer(Modifier.height(8.dp))
            GhostButton("去建人物卡", onClick = {
                vm.dismissPicker()
                vm.selectTab(Tab.CARDS)
            })
        } else {
            Spacer(Modifier.height(16.dp))
            SectionTitle("或者用已有的人物卡")
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cards.forEach { card ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Ink.SurfaceHigh)
                            .clickable { vm.confirmWithFace(FaceSource.Card(card.id)) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardThumb(vm = vm, name = card.coverName, width = 46)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(card.name, style = MaterialTheme.typography.titleMedium, color = Ink.TextPrimary)
                            Text(
                                if (card.hasCardImage) "三视图已就绪" else "只有源图（效果会弱一些）",
                                style = MaterialTheme.typography.bodySmall,
                                color = Ink.TextTertiary,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (card.isDefault) Badge("默认")
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("画幅")
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Constants.ASPECT_OPTIONS.forEach { option ->
                Chip(option, vm.aspect == option, { vm.updateAspect(option) })
            }
        }
    }
}

/**
 * 临时参考脸区块（选脸面板与自定义面板共用）。
 *
 * 未选时是一整行入口；已选时变成缩略图 + 「换一张 / 存成人物卡 / 用这张生成」。
 *
 * 为什么上传完不自动提交：相册里点错一张太常见，自动提交等于白烧一次生成，
 * 而你连缩略图都没看清。多一次点击换一次「先看清楚」的机会，划算。
 */
@Composable
private fun TempFaceBlock(
    vm: AppViewModel,
    onPick: () -> Unit,
    onUse: ((String) -> Unit)? = null,
) {
    val name = vm.tempFaceName
    val useAction = onUse

    if (name == null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Ink.SurfaceHigh)
                .border(1.dp, Ink.Line, RoundedCornerShape(16.dp))
                .clickable(onClick = onPick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Ink.Blue.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("+", fontSize = 21.sp, color = Ink.Blue)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    "上传一张照片当参考脸",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink.TextPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "不用建卡；单人正脸、光线均匀效果最好",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Ink.Blue.copy(alpha = 0.10f))
            .border(1.dp, Ink.Blue.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardThumb(vm = vm, name = name, width = 46)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "临时照片",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink.TextPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "只用这一次",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.TextTertiary,
                    )
                    Spacer(Modifier.width(8.dp))
                    // 好用就留下：复用现成的「导入成品卡」路径，不引入新概念
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Ink.Blue.copy(alpha = 0.14f))
                            .clickable { vm.saveTempFaceAsCard() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            "存成人物卡",
                            style = MaterialTheme.typography.labelSmall,
                            color = Ink.Blue,
                        )
                    }
                }
            }
            Text(
                "换一张",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPick)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        if (useAction != null) PrimaryButton("用这张生成", onClick = { useAction(name) })
    }
}

/** 拍一套：配比 + 是否带人脸。 */
@Composable
private fun SuiteSheet(vm: AppViewModel) {
    val hasCard = vm.cards.value.any { it.hasCardImage }

    BottomSheet(onDismiss = vm::dismissSuiteSheet) {
        Text("拍一套", style = MaterialTheme.typography.titleLarge, color = Ink.TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "用这张图的造型和场景，延展出一组同一场景下的新照片。",
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextSecondary,
        )

        Spacer(Modifier.height(16.dp))
        SectionTitle("配比")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteMixOption(vm, "4 张人像", 4, 0)
            SuiteMixOption(vm, "2 人像 + 2 配图", 2, 2)
            SuiteMixOption(vm, "4 张配图（细节/环境）", 0, 4)
        }

        if (hasCard && vm.suitePortrait > 0) {
            Spacer(Modifier.height(16.dp))
            SectionTitle("人脸参考")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("带我的脸", vm.suiteUseFace, { vm.useSuiteFace(true) })
                Chip("只用底图的脸", !vm.suiteUseFace, { vm.useSuiteFace(false) })
            }
        }

        Spacer(Modifier.height(18.dp))
        PrimaryButton(
            text = "开始生成",
            onClick = {
                val face = if (vm.suiteUseFace) vm.defaultUsableCardId()?.let { FaceSource.Card(it) } else null
                vm.confirmSuite(face)
            },
        )
    }
}

@Composable
private fun SuiteMixOption(vm: AppViewModel, label: String, portrait: Int, scene: Int) {
    val selected = vm.suitePortrait == portrait && vm.suiteScene == scene
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Ink.Blue.copy(alpha = 0.14f) else Ink.SurfaceHigh)
            .border(
                1.dp,
                if (selected) Ink.Blue.copy(alpha = 0.7f) else Color.Transparent,
                RoundedCornerShape(14.dp),
            )
            .clickable { vm.setSuiteMix(portrait, scene) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) Ink.TextPrimary else Ink.TextSecondary,
        )
    }
}

/** 自定义：自己写提示词，可选带脸。 */
@Composable
private fun CustomSheet(vm: AppViewModel, onPickFace: () -> Unit) {
    val cards = vm.cards.value

    BottomSheet(onDismiss = vm::dismissCustomSheet) {
        Text("自定义", style = MaterialTheme.typography.titleLarge, color = Ink.TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            "写下你想生成的画面。这张图会作为构图参考一起提交。",
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextSecondary,
        )

        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = vm.customPrompt,
            onValueChange = vm::updateCustomPrompt,
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
            placeholder = {
                Text("例如：黄昏的街边咖啡馆，暖调逆光…", style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
            },
            textStyle = MaterialTheme.typography.bodySmall,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Ink.SurfaceHigh,
                unfocusedContainerColor = Ink.SurfaceHigh,
                focusedBorderColor = Ink.Blue.copy(alpha = 0.5f),
                unfocusedBorderColor = Color.Transparent,
                cursorColor = Ink.Blue,
                focusedTextColor = Ink.TextPrimary,
                unfocusedTextColor = Ink.TextPrimary,
            ),
        )

        Spacer(Modifier.height(14.dp))
        SectionTitle("画幅")
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Constants.ASPECT_OPTIONS.forEach { option ->
                Chip(option, vm.aspect == option, { vm.updateAspect(option) })
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("参考脸（可选）")
        Spacer(Modifier.height(8.dp))
        // 这里不给块内主按钮：底部那颗按钮会随「有没有临时脸」自动改名，
        // 一屏只留一个主操作，不会出现两个蓝按钮抢视线
        TempFaceBlock(vm = vm, onPick = onPickFace)

        if (cards.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "或者用已有的人物卡",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cards.forEach { card ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Ink.SurfaceHigh)
                            .clickable { vm.confirmCustom(FaceSource.Card(card.id)) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardThumb(vm = vm, name = card.coverName, width = 38)
                        Spacer(Modifier.width(10.dp))
                        Text(card.name, style = MaterialTheme.typography.bodyMedium, color = Ink.TextPrimary)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        // 面板是独立窗口，错误提示必须画在面板里——否则「提示词不能为空」会显示在面板背后的页面上
        vm.actionError?.let {
            InlineError(it)
            Spacer(Modifier.height(8.dp))
        }
        val temp = vm.tempFaceName
        PrimaryButton(
            text = if (temp != null) "用这张脸生成" else "不带脸，直接生成",
            onClick = { vm.confirmCustom(temp?.let { FaceSource.Photo(it) }) },
        )
    }
}

// ---------------------------------------------------------------- 小部件

/** 人物卡 / 相册里的方形缩略图。 */
/**
 * 人物卡缩略图。
 *
 * 默认 `Crop` 适合选卡时的小方块；人物卡列表要看完整三视图，就传 `fit = true`
 * 并把宽高按 16:9 给（三张脸并排，方形裁切会把两侧切掉）。
 */
@Composable
fun CardThumb(
    vm: AppViewModel,
    name: String?,
    width: Int,
    height: Int = width,
    fit: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val file = name?.let(vm::imageFile)
    Box(
        modifier = Modifier
            .size(width.dp, height.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Ink.SurfaceHigh)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (file != null && file.exists()) {
            AsyncImage(
                model = file,
                contentDescription = null,
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("—", style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
        }
    }
}

@Composable
fun Badge(text: String) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(Ink.Blue.copy(alpha = 0.18f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Ink.Blue)
    }
}

/** 底部面板统一外观：圆角、暗面、留足安全区。 */
@Composable
fun BottomSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onDismiss),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Ink.Surface)
                    .clickable(enabled = false) {}
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                content()
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText("prompt", text))
}

/** 反推方案选择条，设置页与预览页共用。 */
@Composable
fun ProfileChips(currentId: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Prompts.Profile.entries.forEach { profile ->
            val selected = profile.id == currentId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) Ink.Blue.copy(alpha = 0.14f) else Ink.SurfaceHigh)
                    .border(
                        1.dp,
                        if (selected) Ink.Blue.copy(alpha = 0.7f) else Color.Transparent,
                        RoundedCornerShape(14.dp),
                    )
                    .clickable { onSelect(profile.id) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Column {
                    Text(
                        profile.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) Ink.TextPrimary else Ink.TextSecondary,
                    )
                    Text(profile.desc, style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
                }
            }
        }
    }
}
