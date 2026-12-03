package com.shiying.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.shiying.app.core.Origin
import com.shiying.app.data.store.AlbumItem
import com.shiying.app.data.store.GenerateTask
import com.shiying.app.data.store.TaskStatus
import com.shiying.app.data.store.TaskType
import com.shiying.app.data.store.UsageRecord
import com.shiying.app.ui.theme.Ink
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AlbumSegment { WORKS, RECORDS }

/**
 * 相册：所有生成结果和保存过的原图。
 *
 * 为什么生成中的任务也放在这里：用户点完「换脸」后最想知道的是「好了没」。
 * 任务和结果同屏，就不用再去找一个「任务中心」——对它来说那本来就是一件事。
 *
 * 「记录」是同一批操作的另一面：作品看结果，记录看出处（哪个帖子、第几张、用哪张卡）。
 * 两者放一起而不是新开一页，是因为用户想「回看出处」的时机，通常就是翻相册的时候。
 */
@Composable
fun AlbumScreen(
    vm: AppViewModel,
    items: List<AlbumItem>,
    tasks: List<GenerateTask>,
    usage: List<UsageRecord>,
) {
    var segment by remember { mutableStateOf(AlbumSegment.WORKS) }
    var viewingRecord by remember { mutableStateOf<UsageRecord?>(null) }
    // 清空记录不可恢复（图删了能重生成，记录删了就没了），所以做成两步：先问、再确认
    var clearArmed by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "相册",
            subtitle = when (segment) {
                AlbumSegment.WORKS -> "${items.size} 张"
                AlbumSegment.RECORDS -> "${usage.size} 条记录"
            },
            action = {
                when {
                    // 原来这里写「清理记录」，现在「记录」是另一个东西了，改成「清理任务」免得点错
                    segment == AlbumSegment.WORKS && tasks.any { it.status != TaskStatus.RUNNING } ->
                        TextButton(onClick = vm::clearFinishedTasks) {
                            Text("清理任务", style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
                        }

                    segment == AlbumSegment.RECORDS && usage.isNotEmpty() ->
                        TextButton(onClick = {
                            if (clearArmed) {
                                vm.clearUsage()
                                clearArmed = false
                            } else {
                                clearArmed = true
                            }
                        }) {
                            Text(
                                if (clearArmed) "确认清空" else "清空",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (clearArmed) Ink.Coral else Ink.TextTertiary,
                            )
                        }
                }
            },
        )

        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                text = "作品",
                selected = segment == AlbumSegment.WORKS,
                onClick = {
                    segment = AlbumSegment.WORKS
                    clearArmed = false
                },
            )
            Chip(
                text = "记录",
                selected = segment == AlbumSegment.RECORDS,
                onClick = { segment = AlbumSegment.RECORDS },
            )
        }

        Spacer(Modifier.height(6.dp))

        when (segment) {
            AlbumSegment.WORKS -> WorksPane(
                vm = vm,
                albumItems = items,
                tasks = tasks,
                onOpen = vm::openAlbumPreview,
            )

            AlbumSegment.RECORDS -> RecordsPane(
                vm = vm,
                records = usage,
                onViewResult = { viewingRecord = it },
            )
        }
    }

    vm.albumPreview?.let { item ->
        AlbumPreview(
            vm = vm,
            item = item,
            // 图的出身：同一张图可能被多次引用，取最近一条记录即可
            source = usage.firstOrNull { item.imageName in it.resultNames },
        )
    }

    viewingRecord?.let { record ->
        val names = record.resultNames.filter { vm.imageFile(it)?.exists() == true }
        // 结果图可能已被相册淘汰。这里不写 state 兜底（组合期回写会触发重组告警），
        // 空列表就什么都不渲染，用户关掉或点别处即恢复
        if (names.isNotEmpty()) {
            ImageViewer(
                title = "${taskLabel(record.action)} · ${platformLabel(record.platform)}",
                images = names.map { ViewerImage(it, "结果") },
                resolve = vm::imageFile,
                onDismiss = { viewingRecord = null },
                caption = sourceLine(record),
            )
        }
    }
}

// ---------------------------------------------------------------- 作品

@Composable
private fun WorksPane(
    vm: AppViewModel,
    albumItems: List<AlbumItem>,
    tasks: List<GenerateTask>,
    onOpen: (AlbumItem) -> Unit,
) {
    val active = tasks.filter { it.status == TaskStatus.RUNNING }
    val failed = tasks.filter { it.status == TaskStatus.FAILED }.take(2)

    Column(modifier = Modifier.fillMaxSize()) {
        if (active.isNotEmpty() || failed.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                active.forEach { task ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Ink.Surface)
                            .padding(13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(task.type.label, style = MaterialTheme.typography.bodyMedium, color = Ink.TextPrimary)
                        Spacer(Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f)) { ThinProgress(task.progress) }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            task.statusText ?: "${task.progress}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ink.TextTertiary,
                        )
                    }
                }
                failed.forEach { task ->
                    Text(
                        "${task.type.label}失败：${task.error ?: "未知原因"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.Coral,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        if (albumItems.isEmpty() && active.isEmpty()) {
            EmptyState(
                title = "相册是空的",
                hint = "提取一张图，试试反推、换脸或配图",
            )
            return@Column
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(albumItems, key = { it.id }) { item ->
                val file = vm.imageFile(item.imageName)
                Box(
                    modifier = Modifier
                        .aspectRatio(0.78f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ink.SurfaceHigh)
                        .clickable { onOpen(item) },
                ) {
                    if (file != null && file.exists()) {
                        AsyncImage(
                            model = file,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            taskLabel(item.taskType),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 记录

@Composable
private fun RecordsPane(
    vm: AppViewModel,
    records: List<UsageRecord>,
    onViewResult: (UsageRecord) -> Unit,
) {
    if (records.isEmpty()) {
        EmptyState(
            title = "还没有使用记录",
            hint = "在帖子图上做过换脸、重绘、反推或配图，这里就会留下一条",
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        listItems(records, key = { it.id }) { record ->
            RecordRow(vm = vm, record = record, onViewResult = onViewResult)
        }
    }
}

@Composable
private fun RecordRow(
    vm: AppViewModel,
    record: UsageRecord,
    onViewResult: (UsageRecord) -> Unit,
) {
    val context = LocalContext.current
    val cardAlive = record.cardId != null && vm.cards.value.any { it.id == record.cardId }
    val hasResult = record.resultNames.any { vm.imageFile(it)?.exists() == true }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Ink.Surface)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                taskLabel(record.action),
                style = MaterialTheme.typography.bodyMedium,
                color = Ink.TextPrimary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (record.isFailed) "失败" else "成功",
                style = MaterialTheme.typography.bodySmall,
                color = if (record.isFailed) Ink.Coral else Ink.TextTertiary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                timeText(record.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
            )
        }

        Spacer(Modifier.height(5.dp))

        // 出处：平台 + 第几张（+ 作者）。帖子标题太长时不放，链接本身就是凭据
        Text(
            buildString {
                append("来自 ").append(platformLabel(record.platform))
                if (record.platform != Origin.PLATFORM_ALBUM) {
                    append(" 第 ").append(record.imageIndex + 1).append(" 张")
                    record.postAuthor?.let { append(" · @").append(it) }
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextSecondary,
        )

        Spacer(Modifier.height(2.dp))

        Text(
            "用卡：${cardText(record, cardAlive)}",
            style = MaterialTheme.typography.bodySmall,
            color = if (record.faceKind == UsageRecord.FACE_CARD && !cardAlive) Ink.TextTertiary else Ink.TextSecondary,
        )

        record.error?.let {
            Spacer(Modifier.height(3.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = Ink.Coral,
                maxLines = 2,
            )
        }

        Spacer(Modifier.height(11.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 主操作是复制而不是直接打开：小红书链接带 xsec_token，过一段时间必然失效。
            // 相册二次创作可能查不到上游链接，那种情况就不给这颗按钮，别摆一个点了没反应的
            if (record.sourceUrl.isNotBlank()) {
                GhostButton(
                    text = if (record.platform == Origin.PLATFORM_ALBUM) "复制原帖" else "复制链接",
                    onClick = {
                        copyText(context, record.sourceUrl)
                        vm.showBanner("链接已复制")
                    },
                )
            }
            if (hasResult) {
                GhostButton("看结果", onClick = { onViewResult(record) })
            }
        }
    }
}

// ---------------------------------------------------------------- 预览

@Composable
private fun AlbumPreview(
    vm: AppViewModel,
    item: AlbumItem,
    source: UsageRecord?,
) {
    val context = LocalContext.current
    val file = vm.imageFile(item.imageName)

    // 返回键先关预览，而不是退出 App
    androidx.activity.compose.BackHandler { vm.closeAlbumPreview() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink.Base)
            .clickable(onClick = vm::closeAlbumPreview),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = vm::closeAlbumPreview),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 17.sp, color = Ink.TextSecondary)
                }
                Spacer(Modifier.weight(1f))
                MicroLabel(taskLabel(item.taskType))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (file != null && file.exists()) {
                    AsyncImage(
                        model = file,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp)),
                    )
                }
            }

            source?.let {
                Text(
                    sourceLine(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            if (vm.albumAnalyzing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Ink.Blue,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("反推中…", style = MaterialTheme.typography.bodySmall, color = Ink.TextSecondary)
                }
            }

            vm.albumPrompt?.let { text ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ink.Surface)
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("反推结果")
                        Spacer(Modifier.weight(1f))
                        Text(
                            "复制",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ink.Blue,
                            modifier = Modifier
                                .clickable { copyText(context, text); vm.showBanner("提示词已复制") }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Text(
                            "改词生成",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ink.Blue,
                            modifier = Modifier
                                .clickable { vm.useAlbumPromptForCustom() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(modifier = Modifier.heightIn(max = 132.dp).verticalScroll(rememberScrollState())) {
                        Text(text, style = MaterialTheme.typography.bodySmall, color = Ink.TextSecondary)
                    }
                }
            }

            vm.actionError?.let {
                InlineError(it)
                Spacer(Modifier.height(8.dp))
            }

            // 展开态直接给动作，不再套一层弹窗：这张图现在最该做的事就是"接着做"，
            // 多一层面板等于多点一次，还多一个要关的窗口
            if (vm.albumActionSheet) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionPill("换脸", primary = true) { vm.requestAction(TaskType.FACESWAP) }
                    ActionPill("重绘") { vm.requestAction(TaskType.REDRAW) }
                    ActionPill("配图") { vm.requestAction(TaskType.SUITE) }
                    ActionPill("自定义") { vm.requestAction(TaskType.CUSTOM) }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "重绘会先反推一次拿提示词，比换脸多一步。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                GhostButton(
                    text = "收起",
                    onClick = vm::dismissAlbumActions,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                // 成品不该是终点，而是下一轮的底图
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton(
                        text = "再做一次",
                        onClick = vm::openAlbumActions,
                        modifier = Modifier.weight(1f),
                        tint = Ink.Blue,
                    )
                    GhostButton(
                        text = "存到系统相册",
                        onClick = { vm.saveAlbumItemToGallery(item) },
                        modifier = Modifier.weight(1f),
                        tint = Ink.TextPrimary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton(
                        text = if (vm.albumAnalyzing) "反推中…" else "反推这张",
                        onClick = vm::analyzeAlbum,
                        modifier = Modifier.weight(1f),
                        enabled = !vm.albumAnalyzing,
                        tint = Ink.TextPrimary,
                    )
                    GhostButton(
                        text = "删除",
                        onClick = {
                            vm.deleteAlbumItem(item.id)
                            vm.closeAlbumPreview()
                        },
                        modifier = Modifier.weight(1f),
                        tint = Ink.Coral,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 文案

private fun sourceLine(record: UsageRecord): String = buildString {
    append("来自 ").append(platformLabel(record.platform))
    if (record.platform != Origin.PLATFORM_ALBUM) {
        append(" 第 ").append(record.imageIndex + 1).append(" 张")
    }
    when (record.faceKind) {
        UsageRecord.FACE_CARD -> record.cardName?.let { append(" · 用卡 ").append(it) }
        UsageRecord.FACE_PHOTO -> append(" · 用临时照片")
    }
}

private fun cardText(record: UsageRecord, alive: Boolean): String = when (record.faceKind) {
    UsageRecord.FACE_CARD -> {
        val name = record.cardName ?: "人物卡"
        if (alive) name else "$name（已删除）"
    }
    UsageRecord.FACE_PHOTO -> "临时照片"
    else -> "没用脸"
}

private fun platformLabel(platform: String): String = when (platform) {
    "XIAOHONGSHU" -> "小红书"
    "INSTAGRAM" -> "Instagram"
    Origin.PLATFORM_ALBUM -> "相册"
    else -> "网页"
}

private val recordTimeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

private fun timeText(at: Long): String = recordTimeFormat.format(Date(at))

private fun copyText(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText("link", text))
}

private fun taskLabel(key: String?): String = when (key) {
    "faceswap" -> "换脸"
    "redraw" -> "重绘"
    "suite" -> "配图"
    "personCard" -> "人物卡"
    "custom" -> "自定义"
    "analyze" -> "反推"
    else -> "图片"
}
