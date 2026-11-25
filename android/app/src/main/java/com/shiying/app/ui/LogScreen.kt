package com.shiying.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shiying.app.core.log.LogEntry
import com.shiying.app.core.log.LogLevel
import com.shiying.app.core.log.LogStage
import com.shiying.app.ui.theme.Ink
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 日志页。
 *
 * 不做「纯文本大段倾倒」——一次解析十几条，混在一起看不出断在哪。
 * 每条都带阶段标签（RESOLVE / NET / PARSE / AI …）和等宽键值对，
 * 扫一眼就能定位到是哪一段断的。
 */
@Composable
fun LogScreen(vm: AppViewModel) {
    val logs by vm.logs.collectAsState()
    val context = LocalContext.current
    val reversed = logs.asReversed()

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "解析日志",
            subtitle = "最近 ${logs.size} 条",
            onBack = vm::closeLogs,
            action = {
                TextButton(onClick = {
                    copyToClipboard(context, logs.joinToString("\n") { render(it) })
                }) {
                    Text("复制", style = MaterialTheme.typography.bodySmall, color = Ink.Blue)
                }
            },
        )

        if (reversed.isEmpty()) {
            EmptyState(
                title = "还没有日志",
                hint = "解析一次笔记，这里会出现每个阶段的时间与结果",
            )
            return@Column
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(reversed, key = { it.timeMillis.toString() + it.message }) { entry ->
                LogRow(entry)
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(Ink.Surface)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                timeOf(entry.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = Ink.TextTertiary,
                fontSize = 10.sp,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(stageColor(entry.stage).copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    entry.stage.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = stageColor(entry.stage),
                    fontSize = 9.sp,
                )
            }
            Spacer(Modifier.weight(1f))
            if (entry.level != LogLevel.INFO) {
                Text(
                    entry.level.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = levelColor(entry.level),
                    fontSize = 9.sp,
                )
            }
        }

        Text(
            entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.TextPrimary,
        )

        if (entry.fields.isNotEmpty()) {
            Text(
                entry.fields.entries.joinToString("  ") { "${it.key}=${it.value}" },
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
            )
        }
    }
}

private fun render(entry: LogEntry): String {
    val fields = if (entry.fields.isEmpty()) "" else
        "  " + entry.fields.entries.joinToString("  ") { "${it.key}=${it.value}" }
    return "${timeOf(entry.timeMillis)} [${entry.level.name.first()}${entry.stage.name}] ${entry.message}$fields"
}

private fun timeOf(millis: Long): String = LocalDateTime
    .ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))

/** 阶段配色：同一类的用同一色系，扫读时靠颜色分组。 */
private fun stageColor(stage: LogStage): Color = when (stage) {
    LogStage.INPUT, LogStage.RESOLVE -> Ink.Blue
    LogStage.NET, LogStage.PARSE -> Ink.Violet
    LogStage.IMAGE, LogStage.STORE -> Ink.Green
    LogStage.HANDOFF, LogStage.TASK -> Ink.TextSecondary
    LogStage.AI -> Ink.Coral
    LogStage.APP -> Ink.TextTertiary
}

private fun levelColor(level: LogLevel): Color = when (level) {
    LogLevel.ERROR -> Ink.Coral
    LogLevel.WARN -> Color(0xFFD8A34A)
    LogLevel.DEBUG -> Ink.TextTertiary
    LogLevel.INFO -> Ink.TextSecondary
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText("logs", text))
}
