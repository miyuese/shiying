package com.shiying.app.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shiying.app.core.Constants
import com.shiying.app.data.settings.ApiConfig
import com.shiying.app.data.settings.AppSettings
import com.shiying.app.ui.theme.Ink

/**
 * 设置。
 *
 * 反推和生图分成两块独立配置，不是把简单的事做复杂：
 * 这两件事的最佳模型不同、常常也不在同一个服务商，混成一套时
 * 出问题连「是反推慢还是出图慢」都分不清。
 * 但默认地址给的是同一套，一个 Key 两边填也不会麻烦。
 */
@Composable
fun SettingsScreen(vm: AppViewModel, settings: AppSettings?) {
    if (settings == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("读取配置…", style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenHeader(title = "设置", subtitle = "接口、方案与日志")

        Column(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---------------------------------------------------- 反推
            Panel {
                SectionTitle("反推接口") {
                    TextButton(onClick = vm::copyImageConfigToAnalyze) {
                        Text("用生图的", style = MaterialTheme.typography.bodySmall, color = Ink.Blue)
                    }
                }
                Text(
                    "看图出提示词用的模型。和生图分开配，日志里才分得清谁慢。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
                Spacer(Modifier.height(12.dp))
                ApiFields(config = settings.analyze, onSave = vm::saveAnalyzeConfig)
            }

            // ---------------------------------------------------- 生图
            Panel {
                SectionTitle("生图接口")
                Text(
                    "换脸、重绘、拍一套、人物卡都走这里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
                Spacer(Modifier.height(12.dp))
                ApiFields(config = settings.image, onSave = vm::saveImageConfig)

                Spacer(Modifier.height(16.dp))
                SectionTitle("画质")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Constants.GENERATE_QUALITIES.forEach { level ->
                        Chip(level, settings.quality == level, { vm.setQuality(level) })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "1K 用固定像素、兼容性最好；2K/4K 按画幅比例下单，部分服务商不支持。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
            }

            // ---------------------------------------------------- 反推方案
            Panel {
                SectionTitle("反推方案")
                Text(
                    "决定「怎么描述一张图」。默认的通用快速反推适合绝大多数场景。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
                Spacer(Modifier.height(12.dp))
                ProfileChips(settings.analyzeProfileId, vm::setProfile)
            }

            // ---------------------------------------------------- 日志
            Panel {
                SectionTitle("日志")
                ToggleRow(
                    title = "记录 DEBUG 细节",
                    subtitle = "开启后每张图的探测、字节数都会记，排查用",
                    checked = settings.debugLog,
                    onChange = vm::setDebugLog,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton("查看日志", onClick = vm::openLogs, modifier = Modifier.weight(1f))
                    GhostButton("清空", onClick = vm::clearLogs, tint = Ink.Coral)
                }
            }

            // ---------------------------------------------------- 存储
            Panel {
                SectionTitle("存储")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("图片占用", style = MaterialTheme.typography.bodyMedium, color = Ink.TextSecondary)
                    Spacer(Modifier.weight(1f))
                    Text(vm.storageUsedText(), style = MaterialTheme.typography.bodyMedium, color = Ink.TextPrimary)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "相册超过 ${Constants.ALBUM_PAGE_SIZE * 8} 张后会自动清理最旧的，避免无声吃掉几个 G。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                )
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "拾影 · 安卓版",
                style = MaterialTheme.typography.bodySmall,
                color = Ink.TextTertiary,
                modifier = Modifier.padding(start = 4.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 三个字段 + 保存。地址和 Key 都空着也能存，只是不能用——比强制填更少摩擦。 */
@Composable
private fun ApiFields(config: ApiConfig, onSave: (String, String, String) -> Unit) {
    var baseUrl by remember(config.baseUrl, config.apiKey, config.model) { mutableStateOf(config.baseUrl) }
    var apiKey by remember(config.baseUrl, config.apiKey, config.model) { mutableStateOf(config.apiKey) }
    var model by remember(config.baseUrl, config.apiKey, config.model) { mutableStateOf(config.model) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field("接口地址", baseUrl, { baseUrl = it }, "https://…/v1", KeyboardType.Uri)
        Field("API Key", apiKey, { apiKey = it }, "sk-…", KeyboardType.Password, masked = true)
        Field("模型", model, { model = it }, "gpt-image-2", KeyboardType.Text)
        Spacer(Modifier.height(2.dp))
        PrimaryButton("保存", onClick = { onSave(baseUrl, apiKey, model) })
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType,
    masked: Boolean = false,
) {
    var reveal by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(label)
            if (masked) {
                Spacer(Modifier.weight(1f))
                Text(
                    if (reveal) "隐藏" else "显示",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.TextTertiary,
                    modifier = Modifier.clickable { reveal = !reveal },
                )
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(placeholder, style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
            },
            textStyle = MaterialTheme.typography.bodySmall,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Next),
            visualTransformation = if (masked && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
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

/** 开关行。自己画而不引 Switch：默认 Switch 的绿色和这套色板不搭。 */
@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Ink.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Ink.TextTertiary)
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(CircleShape)
                .background(if (checked) Ink.Blue else Ink.SurfaceHigh),
        ) {
            Box(
                modifier = Modifier
                    .padding(3.dp)
                    .width(20.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart),
            )
        }
    }
}
