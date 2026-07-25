package cc.qint.m4atrimmer.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cc.qint.m4atrimmer.domain.TimeInput
import cc.qint.m4atrimmer.domain.TimeInputValidator
import cc.qint.m4atrimmer.domain.TimeValidation
import cc.qint.m4atrimmer.media.AudioFileProcessor
import cc.qint.m4atrimmer.media.M4aInspector
import cc.qint.m4atrimmer.media.ProcessingException
import cc.qint.m4atrimmer.media.readableMessage
import cc.qint.m4atrimmer.model.AudioInfo
import cc.qint.m4atrimmer.model.OutputMode
import cc.qint.m4atrimmer.model.ProcessProgress
import cc.qint.m4atrimmer.model.ProcessResult
import cc.qint.m4atrimmer.model.UiMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrimmerUiState(
    val audioInfo: AudioInfo? = null,
    val timeInput: TimeInput = TimeInput(),
    val outputMode: OutputMode = OutputMode.SAVE_NEW,
    val isInspecting: Boolean = false,
    val progress: ProcessProgress? = null,
    val message: UiMessage? = null,
    val result: ProcessResult? = null,
) {
    val isProcessing: Boolean get() = progress != null
    val validation: TimeValidation
        get() = TimeInputValidator.validate(timeInput, audioInfo?.durationUs)
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val inspector = M4aInspector(resolver)
    private val processor = AudioFileProcessor(resolver, application.cacheDir)

    private val _state = MutableStateFlow(TrimmerUiState())
    val state: StateFlow<TrimmerUiState> = _state.asStateFlow()

    private var inspectionJob: Job? = null
    private var processingJob: Job? = null

    fun selectAudio(uri: Uri, grantedFlags: Int) {
        if (_state.value.isProcessing) return
        inspectionJob?.cancel()
        inspectionJob = viewModelScope.launch {
            _state.update {
                it.copy(isInspecting = true, audioInfo = null, result = null, message = null)
            }
            try {
                val persistFlags = grantedFlags and (
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                if (persistFlags != 0) {
                    runCatching { resolver.takePersistableUriPermission(uri, persistFlags) }
                }
                val info = inspector.inspect(uri, grantedFlags)
                _state.update {
                    it.copy(
                        audioInfo = info,
                        outputMode = OutputMode.SAVE_NEW,
                        isInspecting = false,
                        message = null,
                    )
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isInspecting = false) }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        isInspecting = false,
                        message = UiMessage.Error(error.userFacingMessage("读取文件失败")),
                    )
                }
            }
        }
    }

    fun updateHours(value: String) = updateTime(hours = sanitize(value, 4))
    fun updateMinutes(value: String) = updateTime(minutes = sanitize(value, 2))
    fun updateSeconds(value: String) = updateTime(seconds = sanitize(value, 2))

    fun setOutputMode(mode: OutputMode) {
        val info = _state.value.audioInfo
        if (mode == OutputMode.REPLACE_ORIGINAL && info?.canReplace != true) return
        if (!_state.value.isProcessing) _state.update { it.copy(outputMode = mode, message = null) }
    }

    fun saveAsNew(destinationUri: Uri, outputName: String) {
        val current = _state.value
        val info = current.audioInfo ?: return
        val valid = current.validation as? TimeValidation.Valid ?: return
        runProcess {
            processor.saveAsNew(
                sourceUri = info.uri,
                destinationUri = destinationUri,
                outputName = outputName,
                removeDurationUs = valid.removeDurationUs,
                expectedDurationUs = valid.remainingDurationUs,
                onProgress = ::publishProgress,
            )
        }
    }

    fun replaceOriginal() {
        val current = _state.value
        val info = current.audioInfo ?: return
        if (!info.canReplace) {
            _state.update { it.copy(message = UiMessage.Error(info.replaceUnavailableReason.orEmpty())) }
            return
        }
        val valid = current.validation as? TimeValidation.Valid ?: return
        runProcess {
            processor.replaceOriginal(
                sourceUri = info.uri,
                sourceName = info.displayName,
                originalDurationUs = info.durationUs,
                removeDurationUs = valid.removeDurationUs,
                expectedDurationUs = valid.remainingDurationUs,
                onProgress = ::publishProgress,
            )
        }
    }

    fun cancelProcessing() {
        val progress = _state.value.progress ?: return
        if (progress.stage.cancellable) processingJob?.cancel()
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun runProcess(block: suspend () -> ProcessResult) {
        if (processingJob?.isActive == true) return
        processingJob = viewModelScope.launch {
            _state.update { it.copy(result = null, message = null) }
            try {
                val result = block()
                _state.update {
                    it.copy(
                        audioInfo = if (result.replacedOriginal) {
                            it.audioInfo?.copy(durationUs = result.durationUs, sizeBytes = null)
                        } else {
                            it.audioInfo
                        },
                        progress = null,
                        result = result,
                        message = UiMessage.Success(
                            if (result.replacedOriginal) "裁剪完成，原文件已安全替换"
                            else "裁剪完成，新文件已保存",
                        ),
                    )
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(
                        progress = null,
                        message = UiMessage.Error("任务已取消，原文件未被修改"),
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        progress = null,
                        message = UiMessage.Error(error.userFacingMessage("裁剪失败")),
                    )
                }
            }
        }
    }

    private fun publishProgress(progress: ProcessProgress) {
        _state.update { it.copy(progress = progress) }
    }

    private fun updateTime(hours: String? = null, minutes: String? = null, seconds: String? = null) {
        if (_state.value.isProcessing) return
        _state.update {
            it.copy(
                timeInput = it.timeInput.copy(
                    hours = hours ?: it.timeInput.hours,
                    minutes = minutes ?: it.timeInput.minutes,
                    seconds = seconds ?: it.timeInput.seconds,
                ),
                result = null,
                message = null,
            )
        }
    }

    private fun sanitize(value: String, maxLength: Int): String =
        value.filter(Char::isDigit).take(maxLength)

    private fun Throwable.userFacingMessage(prefix: String): String = when (this) {
        is ProcessingException -> message ?: prefix
        else -> "$prefix：${readableMessage()}"
    }
}
