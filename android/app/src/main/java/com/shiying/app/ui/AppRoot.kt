package com.shiying.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shiying.app.ui.theme.Ink
import kotlinx.coroutines.delay

/**
 * 应用外壳：内容区 + 底部四个页签。
 *
 * 为什么用页签而不是抽屉：这四个入口是并列的日常动作（提取 / 看结果 / 管人物卡 / 改配置），
 * 没有主次之分，平铺出来一眼能看到全貌，比藏进侧边栏少一次点击。
 */
@Composable
fun AppRoot(vm: AppViewModel) {
    val cards by vm.cards.collectAsState()
    val album by vm.album.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val usage by vm.usageRecords.collectAsState()
    val settings by vm.settingsFlow.collectAsState(initial = null)

    // 参考脸选择器挂在根层：底部面板是独立 Dialog 窗口，launcher 放进面板会随开关销毁，
    // 早晚出现「点上传没反应」。根层与应用同生命周期，提取页和相册页共用同一个。
    val facePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(vm::useTempFace) }
    val pickFacePhoto = {
        facePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // 提示条到点自己消失，不用用户去点
    LaunchedEffect(vm.banner) {
        if (vm.banner != null) {
            delay(2600)
            vm.clearBanner()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink.Base)
            .systemBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                when {
                    vm.showLogs -> LogScreen(vm = vm)

                    vm.tab == Tab.EXTRACT -> ExtractScreen(vm = vm)

                    vm.tab == Tab.ALBUM -> AlbumScreen(vm = vm, items = album, tasks = tasks, usage = usage)

                    vm.tab == Tab.CARDS -> PersonCardScreen(vm = vm, cards = cards, tasks = tasks)

                    else -> SettingsScreen(vm = vm, settings = settings)
                }
            }

            // 预览页是全屏的，底部页签要让位
            AnimatedVisibility(visible = vm.previewIndex == null && vm.albumPreview == null && !vm.showLogs) {
                BottomBar(current = vm.tab, onSelect = vm::selectTab)
            }
        }

        vm.banner?.let { text ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 82.dp, start = 24.dp, end = 24.dp)
                    .clip(CircleShape)
                    .background(Ink.SurfaceHigh)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = Ink.TextPrimary)
            }
        }
    }

    // 三个操作面板挂在根层：它们只靠 VM 状态驱动，所以「从帖子」和「从相册」共用同一套，
    // 不需要为相册再复制一份面板与状态
    vm.pickerType?.let { type ->
        CardPickerSheet(vm = vm, type = type, onPickFace = pickFacePhoto)
    }
    if (vm.suiteSheet) SuiteSheet(vm = vm)
    if (vm.customSheet) CustomSheet(vm = vm, onPickFace = pickFacePhoto)
}

@Composable
private fun BottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    val items = listOf(
        Tab.EXTRACT to "提取",
        Tab.ALBUM to "相册",
        Tab.CARDS to "人物卡",
        Tab.SETTINGS to "设置",
    )

    Column {
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Ink.Base)
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            items.forEach { (tab, label) ->
                val selected = tab == current
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .height(2.dp)
                            .fillMaxWidth(0.32f)
                            .clip(CircleShape)
                            .background(if (selected) Ink.Blue else Color.Transparent),
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) Ink.TextPrimary else Ink.TextTertiary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 章节标题：小标签 + 可选右侧操作。 */
@Composable
fun SectionTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MicroLabel(text)
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
    Spacer(Modifier.height(10.dp))
}
