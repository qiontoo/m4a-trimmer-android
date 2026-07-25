package cc.qint.m4atrimmer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.qint.m4atrimmer.domain.TimeValidation
import cc.qint.m4atrimmer.domain.formatDuration
import cc.qint.m4atrimmer.model.AudioInfo
import cc.qint.m4atrimmer.model.OutputMode
import cc.qint.m4atrimmer.model.UiMessage
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimmerScreen(
    viewModel: MainViewModel,
    onChooseFile: () -> Unit,
    onChooseDestination: (String, String) -> Unit,
    onPlay: (android.net.Uri, String) -> Unit,
    onShare: (android.net.Uri, String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showReplaceConfirmation by remember { mutableStateOf(false) }

    if (showReplaceConfirmation) {
        AlertDialog(
            onDismissRequest = { showReplaceConfirmation = false },
            title = { Text("确认替换原文件") },
            text = {
                Text("应用会先备份并验证裁剪结果，只有验证通过后才写回。写回完成后还会再次验证。仍要继续吗？")
            },
            confirmButton = {
                Button(onClick = {
                    showReplaceConfirmation = false
                    viewModel.replaceOriginal()
                }) { Text("确认替换") }
            },
            dismissButton = {
                TextButton(onClick = { showReplaceConfirmation = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("音频裁剪") }) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                OutlinedButton(
                    onClick = onChooseFile,
                    enabled = !state.isProcessing && !state.isInspecting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.isInspecting) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                    }
                    Spacer(Modifier.size(8.dp))
                    Text(if (state.audioInfo == null) "选择音频" else "重新选择音频")
                }
            }

            state.audioInfo?.let { info ->
                item { AudioInfoPanel(info) }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("删除开头时长", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TimeField(
                            value = state.timeInput.hours,
                            label = "小时",
                            enabled = !state.isProcessing,
                            onValueChange = viewModel::updateHours,
                            modifier = Modifier.weight(1f),
                        )
                        TimeField(
                            value = state.timeInput.minutes,
                            label = "分钟",
                            enabled = !state.isProcessing,
                            onValueChange = viewModel::updateMinutes,
                            modifier = Modifier.weight(1f),
                        )
                        TimeField(
                            value = state.timeInput.seconds,
                            label = "秒",
                            enabled = !state.isProcessing,
                            onValueChange = viewModel::updateSeconds,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val validation = state.validation
                    when (validation) {
                        is TimeValidation.Valid -> Text(
                            "裁剪后预计时长：${formatDuration(validation.remainingDurationUs)}",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        is TimeValidation.Invalid -> Text(
                            validation.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            item {
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text("处理方式", style = MaterialTheme.typography.titleMedium)
                ModeRow(
                    selected = state.outputMode == OutputMode.SAVE_NEW,
                    enabled = !state.isProcessing,
                    title = "保存为新文件",
                    description = "原文件保持不变",
                    onClick = { viewModel.setOutputMode(OutputMode.SAVE_NEW) },
                )
                ModeRow(
                    selected = state.outputMode == OutputMode.REPLACE_ORIGINAL,
                    enabled = !state.isProcessing && state.audioInfo?.canReplace == true,
                    title = "替换原文件",
                    description = state.audioInfo?.replaceUnavailableReason
                        ?: "备份、双重验证后安全写回",
                    onClick = { viewModel.setOutputMode(OutputMode.REPLACE_ORIGINAL) },
                )
            }

            state.progress?.let { progress ->
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val fraction = progress.fraction.coerceIn(0f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(progress.stage.label, fontWeight = FontWeight.Medium)
                                Text(
                                    "${(fraction * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (progress.stage.cancellable) {
                                OutlinedButton(
                                    onClick = viewModel::cancelProcessing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Default.Cancel, contentDescription = null)
                                    Spacer(Modifier.size(8.dp))
                                    Text("取消任务")
                                }
                            } else {
                                Text("正在保护原文件，此阶段不可取消", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            if (!state.isProcessing) {
                item {
                    val valid = state.validation is TimeValidation.Valid
                    Button(
                        onClick = {
                            val info = state.audioInfo ?: return@Button
                            if (state.outputMode == OutputMode.SAVE_NEW) {
                                onChooseDestination(defaultOutputName(info), info.outputMimeType)
                            } else {
                                showReplaceConfirmation = true
                            }
                        },
                        enabled = valid && !state.isInspecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Icon(Icons.Default.ContentCut, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("开始裁剪")
                    }
                }
            }

            state.message?.let { message ->
                item { MessagePanel(message) }
            }

            state.result?.let { result ->
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onPlay(result.outputUri, result.outputMimeType) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("播放")
                        }
                        OutlinedButton(
                            onClick = { onShare(result.outputUri, result.outputMimeType) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("分享")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioInfoPanel(info: AudioInfo) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                info.displayName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            InfoLine("文件大小", formatFileSize(info.sizeBytes))
            InfoLine("总时长", formatDuration(info.durationUs))
            InfoLine("编码", info.codecLabel)
            InfoLine("采样率", info.sampleRate?.let { "${it / 1000f} kHz" } ?: "未知")
            InfoLine("声道", when (info.channelCount) { 1 -> "单声道"; 2 -> "立体声"; null -> "未知"; else -> "${info.channelCount} 声道" })
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(0.34f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, modifier = Modifier.weight(0.66f))
    }
}

@Composable
private fun TimeField(
    value: String,
    label: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun ModeRow(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MessagePanel(message: UiMessage) {
    val success = message is UiMessage.Success
    val color = if (success) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
    val textColor = if (success) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = color) {
        Text(
            text = when (message) { is UiMessage.Success -> message.text; is UiMessage.Error -> message.text },
            modifier = Modifier.padding(14.dp),
            color = textColor,
        )
    }
}

private fun defaultOutputName(info: AudioInfo): String {
    val base = info.displayName.substringBeforeLast('.', info.displayName).ifBlank { "音频" }
    return "${base}_裁剪.${info.outputExtension}"
}

private fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes < 0L) return "未知"
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
}
