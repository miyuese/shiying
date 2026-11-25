package com.shiying.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shiying.app.ui.theme.Ink

/**
 * 共用小组件。
 *
 * 这里只放「反复出现且有统一规则」的东西。加之前先问一句：
 * 它出现三次以上了吗？没有就别急着抽象——一个不成熟的抽象比重复更贵。
 */

/** 高字距小标签，PC 端区块标签在手机上的延续（但去掉了编号）。 */
@Composable
fun MicroLabel(text: String, color: Color = Ink.TextTertiary, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = modifier,
    )
}

/** 发丝线。比 Divider 细，配合暗底不显脏。 */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Ink.Line),
    )
}

/** 主操作按钮：胶囊、满宽、高度 50。禁用态是灰底而非半透明，暗底上更干净。 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingText: String = text,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(if (enabled && !loading) Ink.Blue else Ink.SurfaceHigh)
            .clickable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = Ink.TextSecondary,
                )
                Spacer(Modifier.width(9.dp))
            }
            Text(
                if (loading) loadingText else text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled && !loading) Color.White else Ink.TextTertiary,
            )
        }
    }
}

/** 次级按钮：描边胶囊。 */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Ink.TextSecondary,
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .border(1.dp, Ink.Line, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) tint else Ink.TextTertiary,
        )
    }
}

/** 可选标签（画幅、方案、张数都用它）。 */
@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(if (selected) Ink.Blue.copy(alpha = 0.16f) else Ink.Surface)
            .border(
                1.dp,
                if (selected) Ink.Blue.copy(alpha = 0.75f) else Ink.Line,
                CircleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) Ink.TextPrimary else Ink.TextSecondary,
        )
    }
}

/** 卡片容器：统一圆角与内边距，避免每个页面各写一套。 */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Ink.Surface)
            .padding(18.dp),
        content = { content() },
    )
}

/** 页头：返回 + 标题 + 右侧动作。 */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 6.dp else 22.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("←", fontSize = 19.sp, color = Ink.TextSecondary)
            }
        }
        Column(modifier = Modifier.padding(start = if (onBack != null) 2.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Ink.TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
            }
        }
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** 空态：一句说明 + 一句该做什么，不画插画。 */
@Composable
fun EmptyState(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = Ink.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextTertiary,
            textAlign = TextAlign.Center,
        )
    }
}

/** 行内错误提示。红色只用于「需要你处理」的事，不用于普通提示。 */
@Composable
fun InlineError(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Ink.Coral,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    )
}

/** 进度条：细线，不抢视线。 */
@Composable
fun ThinProgress(percent: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(CircleShape)
            .background(Ink.SurfaceHigh),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth((percent / 100f).coerceIn(0f, 1f))
                .height(3.dp)
                .clip(CircleShape)
                .background(Ink.Blue),
        )
    }
}
