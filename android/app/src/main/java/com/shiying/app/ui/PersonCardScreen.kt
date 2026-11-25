package com.shiying.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shiying.app.core.Constants
import com.shiying.app.data.store.GenerateTask
import com.shiying.app.data.store.PersonCard
import com.shiying.app.data.store.PersonCardStore
import com.shiying.app.data.store.TaskStatus
import com.shiying.app.data.store.TaskType
import com.shiying.app.ui.theme.Ink

/**
 * 人物卡。
 *
 * 一张卡 = 一个「身份」。换脸和重绘都靠它提供脸，拍一套可以用它稳住人。
 * 卡上其实有两类图：源图（你上传的）和成品三视图（生成或导入的），
 * 成品优先当身份参考，没成品就退回最后一张源图——所以刚建完卡立刻就能用。
 *
 * 点缩略图或卡名进全屏看图器：56dp 的小格子看不出脸型和骨相，
 * 而「这张卡做得行不行」恰恰只能靠放大 + 和源图对照来判断。
 */
@Composable
fun PersonCardScreen(vm: AppViewModel, cards: List<PersonCard>, tasks: List<GenerateTask>) {
    val running = tasks.firstOrNull { it.type == TaskType.PERSON_CARD && it.status == TaskStatus.RUNNING }
    var pendingUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var viewingId by remember { mutableStateOf<String?>(null) }
    var renamingId by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(Constants.PERSON_CARD_MAX_SOURCES),
    ) { uris -> if (uris.isNotEmpty()) pendingUris = uris }

    val launchPicker = {
        picker.launch(
            androidx.activity.result.PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageOnly,
            ),
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "人物卡",
            subtitle = "${cards.size} 张",
            action = {
                TextButton(onClick = launchPicker) {
                    Text("新建", style = MaterialTheme.typography.bodyMedium, color = Ink.Blue)
                }
            },
        )

        if (running != null) {
            Column(modifier = Modifier.padding(horizontal = 18.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ink.Surface)
                        .padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("生成三视图", style = MaterialTheme.typography.bodyMedium, color = Ink.TextPrimary)
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) { ThinProgress(running.progress) }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        running.statusText ?: "${running.progress}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.TextTertiary,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        if (cards.isEmpty()) {
            EmptyState(
                title = "还没有人物卡",
                hint = "上传 1~5 张自己的照片，会自动生成一张白底三视图卡。\n换脸、重绘、拍一套都会用到它。",
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                cards.forEach { card ->
                    CardRow(
                        vm = vm,
                        card = card,
                        onOpen = { viewingId = card.id },
                        onRename = { renamingId = card.id },
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // 建卡：先问「这些图是？」，顺便把名字定了，省得建完再回来改
    if (pendingUris.isNotEmpty()) {
        var cardName by remember(pendingUris) { mutableStateOf(PersonCardStore.suggestName()) }

        BottomSheet(onDismiss = { pendingUris = emptyList() }) {
            Text("这些图是？", style = MaterialTheme.typography.titleLarge, color = Ink.TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                "选了 ${pendingUris.size} 张。如果是日常照，会先合成一张三视图卡；如果已经是拼好的三视图，直接导入就不必再花钱生成一次。",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextSecondary,
            )
            Spacer(Modifier.height(14.dp))
            NameField(
                value = cardName,
                onChange = { cardName = it },
                placeholder = "给这张卡起个名字",
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton("生成三视图卡（推荐）", onClick = {
                vm.addCard(pendingUris, importAsCard = false, name = cardName)
                pendingUris = emptyList()
            })
            Spacer(Modifier.height(10.dp))
            GhostButton("已经是三视图，直接导入", onClick = {
                vm.addCard(pendingUris, importAsCard = true, name = cardName)
                pendingUris = emptyList()
            }, modifier = Modifier.fillMaxWidth())
        }
    }

    // 改名
    val renaming = renamingId?.let { id -> cards.firstOrNull { it.id == id } }
    if (renaming != null) {
        var text by remember(renaming.id) { mutableStateOf(renaming.name) }

        BottomSheet(onDismiss = { renamingId = null }) {
            Text("重命名", style = MaterialTheme.typography.titleLarge, color = Ink.TextPrimary)
            Spacer(Modifier.height(14.dp))
            NameField(value = text, onChange = { text = it }, placeholder = "给这张卡起个名字")
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                "保存",
                onClick = {
                    vm.renameCard(renaming.id, text)
                    renamingId = null
                },
                enabled = text.isNotBlank(),
            )
        }
    }

    // 看大图
    val viewing = viewingId?.let { id -> cards.firstOrNull { it.id == id } }
    if (viewing != null) {
        ImageViewer(
            title = viewing.name,
            images = viewing.viewerImages(),
            resolve = vm::imageFile,
            onDismiss = { viewingId = null },
        )
    }
}

@Composable
private fun CardRow(
    vm: AppViewModel,
    card: PersonCard,
    onOpen: () -> Unit,
    onRename: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Ink.Surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 16:9 完整显示：方形裁切会把三视图两侧的侧脸直接切掉
            CardThumb(
                vm = vm,
                name = card.coverName,
                width = 108,
                height = 61,
                fit = true,
                onClick = onOpen,
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpen),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        card.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ink.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (card.isDefault) {
                        Spacer(Modifier.width(8.dp))
                        Badge("默认")
                    }
                    // 缩略图和这段文字都可点，箭头是「这里能进去」的显式提示
                    Spacer(Modifier.width(6.dp))
                    Text("›", fontSize = 18.sp, color = Ink.TextTertiary)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    when {
                        card.genError != null -> "生成失败：${card.genError}"
                        // 导入的成品卡没有源图，说「0 张源图」会让人以为缺东西
                        card.sourceCount == 0 -> "成品卡 · 直接当身份用"
                        card.hasCardImage -> "三视图就绪 · ${card.sourceCount} 张源图"
                        else -> "${card.sourceCount} 张源图，尚未生成三视图"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (card.genError != null) Ink.Coral else Ink.TextTertiary,
                )
            }
        }

        // 小屏放不下就横向滚动，不折行——折行会让卡片高度跳
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmallAction("改名", onClick = onRename)
            if (!card.isDefault) {
                SmallAction("设为默认") { vm.setDefaultCard(card.id) }
            }
            if (card.sourceCount > 0) {
                SmallAction(if (card.hasCardImage) "重做三视图" else "生成三视图") {
                    vm.regenerateCard(card.id)
                }
            }
            SmallAction(if (confirmDelete) "确认删除" else "删除", danger = true) {
                if (confirmDelete) vm.deleteCard(card.id) else confirmDelete = true
            }
        }
    }
}

@Composable
private fun SmallAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Ink.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (danger) Ink.Coral else Ink.TextSecondary,
        )
    }
}

/** 名字输入框。settings 里那份 Field 是私有的，且带 key 遮罩逻辑，不适合直接搬。 */
@Composable
private fun NameField(value: String, onChange: (String) -> Unit, placeholder: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MicroLabel("名字")
        OutlinedTextField(
            value = value,
            onValueChange = { next ->
                if (next.length <= Constants.PERSON_CARD_NAME_MAX) onChange(next)
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(placeholder, style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
            },
            textStyle = MaterialTheme.typography.bodySmall,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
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

/**
 * 看图器里的图序：最新的成品排最前（判断效果先看它），往后是历史成品，最后是源图。
 *
 * 源图放后面是为了「对照」——滑回源图才知道三视图像不像本人，
 * 这是「效果行不行」的另一半答案。
 */
private fun PersonCard.viewerImages(): List<ViewerImage> {
    val finished = imageNames.drop(sourceCount)
    val sources = imageNames.take(sourceCount)

    val finishedViews = finished.asReversed().mapIndexed { index, name ->
        ViewerImage(name, if (index == 0) "三视图" else "历史成品 ${index + 1}")
    }
    val sourceViews = sources.mapIndexed { index, name ->
        ViewerImage(name, if (sources.size == 1) "源图" else "源图 ${index + 1}")
    }
    return finishedViews + sourceViews
}
