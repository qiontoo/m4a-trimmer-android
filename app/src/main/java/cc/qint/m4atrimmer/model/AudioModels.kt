package cc.qint.m4atrimmer.model

import android.net.Uri

data class AudioInfo(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long?,
    val durationUs: Long,
    val mimeType: String,
    val codecLabel: String,
    val sampleRate: Int?,
    val channelCount: Int?,
    val processingKind: AudioProcessingKind,
    val outputExtension: String,
    val outputMimeType: String,
    val canReplace: Boolean,
    val replaceUnavailableReason: String? = null,
)

enum class AudioProcessingKind {
    AAC_STREAM_COPY,
    MP3_STREAM_COPY,
    TRANSCODE_TO_M4A,
}

enum class OutputMode {
    SAVE_NEW,
    REPLACE_ORIGINAL,
}

enum class ProcessingStage(val label: String, val cancellable: Boolean) {
    PREPARING("正在准备文件", true),
    BACKING_UP("正在备份原文件", true),
    TRIMMING("正在裁剪音频", true),
    VERIFYING_TEMP("正在完整解码验证结果", true),
    WRITING_OUTPUT("正在写入新文件", true),
    WRITING_ORIGINAL("正在安全写回原文件", false),
    VERIFYING_FINAL("正在验证最终文件", false),
    RESTORING("处理失败，正在恢复原文件", false),
}

data class ProcessProgress(
    val stage: ProcessingStage,
    val fraction: Float?,
)

data class ProcessResult(
    val outputUri: Uri,
    val outputName: String,
    val durationUs: Long,
    val outputMimeType: String,
    val replacedOriginal: Boolean,
)

sealed interface UiMessage {
    data class Success(val text: String) : UiMessage
    data class Error(val text: String) : UiMessage
}
