package com.shiying.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.shiying.app.ui.theme.Ink
import kotlinx.coroutines.launch
import java.io.File

/** 查看器里的一张图。 [label] 是角标，比如「三视图」「源图 2」。 */
data class ViewerImage(val name: String, val label: String)

/**
 * 全屏看大图。
 *
 * 手机上判断一张三视图行不行，靠 56dp 的小格子是不可能的：脸型、骨相、发际线全在里面。
 * 所以这里做的是「能放大、能翻页」的看图器，而不是把缩略图铺满屏幕。
 *
 * 手势为什么不用现成的 `detectTransformGestures` / `detectTapGestures`：
 * 它们会无条件吃掉拖拽事件，外层的横向翻页就再也滑不动了。这里自己判：
 * 两根手指（缩放）或已经放大（平移）才消费事件，其余一律放行给 Pager。
 *
 * 解码尺寸必须显式要原图（[Size.ORIGINAL]）：Coil 默认按布局尺寸解码，
 * 那样放大到 3 倍只会得到一团糊的插值像素，等于白做缩放。
 *
 * 缩放/平移的状态用 [MutableFloatState] 这类对象传进手势，而不是传 lambda：
 * `pointerInput(Unit)` 的闭包只在首次组合时建立，重组不会更新它，
 * 传 lambda 会永远读到初始值（典型表现是 Pinch 一下跳到 1 倍、拖不动）。
 */
@Composable
fun ImageViewer(
    title: String,
    images: List<ViewerImage>,
    resolve: (String) -> File?,
    onDismiss: () -> Unit,
    startIndex: Int = 0,
    /** 底部一行出处说明，比如「来自 小红书 第 2 张 · 用卡 人物卡 QIA5」。 */
    caption: String? = null,
) {
    if (images.isEmpty()) return

    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, images.lastIndex)) { images.size }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val zoom = remember { mutableFloatStateOf(1f) }
    val pan = remember { mutableStateOf(Offset.Zero) }
    val canvas = remember { mutableStateOf(IntSize.Zero) }

    // 翻到下一张必须复位：否则上一张放大的倍数会原样套到下一张上
    LaunchedEffect(pager.currentPage) {
        zoom.floatValue = 1f
        pan.value = Offset.Zero
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Ink.Base)
                // Dialog 是全屏贴边的，不自己让出状态栏/手势条就会被时间和 home 条压住
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ink.TextPrimary,
                    )
                    Text(
                        "${images[pager.currentPage].label} · ${pager.currentPage + 1}/${images.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.TextTertiary,
                    )
                }
                if (zoom.floatValue > 1.01f) {
                    Text(
                        "${(zoom.floatValue * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.Blue,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 17.sp, color = Ink.TextSecondary)
                }
            }

            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                val image = images[page]
                val file = resolve(image.name)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { canvas.value = it }
                        .zoomGestures(zoom = zoom, pan = pan, canvas = canvas),
                    contentAlignment = Alignment.Center,
                ) {
                    if (file != null && file.exists()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(file)
                                .size(Size.ORIGINAL)
                                .build(),
                            contentDescription = image.label,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                // 用 lambda 版 graphicsLayer：缩放/平移在绘制阶段读取，
                                // 手势过程中不触发重组，也就不可能打断手势协程
                                .graphicsLayer {
                                    scaleX = zoom.floatValue
                                    scaleY = zoom.floatValue
                                    translationX = pan.value.x
                                    translationY = pan.value.y
                                },
                        )
                    } else {
                        Text("这张图已经不在了", style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
                    }
                }
            }

            if (images.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {                    images.forEachIndexed { index, image ->
                        val selected = index == pager.currentPage
                        Box(
                            modifier = Modifier
                                .size(64.dp, 40.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Ink.SurfaceHigh)
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) Ink.Blue else Color.Transparent,
                                    shape = RoundedCornerShape(9.dp),
                                )
                                .clickable { scope.launch { pager.animateScrollToPage(index) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            val thumb = resolve(image.name)
                            if (thumb != null) {
                                AsyncImage(
                                    model = thumb,
                                    contentDescription = image.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }

            // 出处放在最底下、缩略条之下：看图时它是最不干扰的信息，
            // 但「这张图怎么来的」又必须当场看得到，而不是退出后再去翻记录
            caption?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 手势

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 4f

/** 双击放大到的倍数。比 2 倍多留一点，看脸型细节刚好。 */
private const val DOUBLE_TAP_SCALE = 2.5f

/**
 * 缩放 / 平移 / 双击。
 *
 * 消费规则是这里唯一的难点：`scale == 1` 且只有一根手指时**什么都不消费**，
 * 事件原样留给外层 [HorizontalPager]，所以没放大时可以正常左右翻页。
 */
private fun Modifier.zoomGestures(
    zoom: MutableFloatState,
    pan: MutableState<Offset>,
    canvas: MutableState<IntSize>,
): Modifier = pointerInput(Unit) {
    var lastTapAt = 0L
    var lastTapPos = Offset.Zero

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downPos = down.position
        var moved = 0f
        var pinched = false

        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) pinched = true

            if (pinched || zoom.floatValue > 1f) {
                val zoomChange = event.calculateZoom()
                val drag = event.calculatePan()
                if (zoomChange != 1f) {
                    zoom.floatValue = (zoom.floatValue * zoomChange).coerceIn(MIN_SCALE, MAX_SCALE)
                }
                if (drag != Offset.Zero) {
                    pan.value = clampPan(pan.value + drag, zoom.floatValue, canvas.value)
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else {
                val change = event.changes.firstOrNull { it.pressed } ?: break
                moved = maxOf(moved, (change.position - downPos).getDistance())
            }
        } while (event.changes.any { it.pressed })

        // 单击不算数，只有「第二下落在第一下附近」才算双击——避免快速点两处误判
        if (!pinched && moved <= viewConfiguration.touchSlop) {
            val now = System.currentTimeMillis()
            val near = (downPos - lastTapPos).getDistance() <= viewConfiguration.touchSlop * 4
            if (now - lastTapAt <= viewConfiguration.doubleTapTimeoutMillis && near) {
                lastTapAt = 0
                if (zoom.floatValue > 1f) {
                    zoom.floatValue = 1f
                    pan.value = Offset.Zero
                } else {
                    zoom.floatValue = DOUBLE_TAP_SCALE
                }
            } else {
                lastTapAt = now
                lastTapPos = downPos
            }
        }
    }
}

/** 把平移限制在「图边缘不外露」的范围内，避免手指一甩图就飞出屏幕。 */
private fun clampPan(raw: Offset, scale: Float, canvas: IntSize): Offset {
    if (scale <= 1f) return Offset.Zero
    val maxX = canvas.width * (scale - 1f) / 2f
    val maxY = canvas.height * (scale - 1f) / 2f
    return Offset(
        raw.x.coerceIn(-maxX, maxX),
        raw.y.coerceIn(-maxY, maxY),
    )
}
