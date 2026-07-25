package cc.qint.m4atrimmer.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TranscodingTrimmer(private val context: Context) {
    suspend fun trim(
        inputUri: Uri,
        outputFile: File,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            outputFile.parentFile?.mkdirs()
            outputFile.delete()
            val handler = Handler(Looper.getMainLooper())
            lateinit var transformer: Transformer
            val progressHolder = ProgressHolder()
            val progressPoll = object : Runnable {
                override fun run() {
                    if (!continuation.isActive) return
                    if (transformer.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress((progressHolder.progress / 100f).coerceIn(0f, 1f))
                    }
                    handler.postDelayed(this, PROGRESS_INTERVAL_MS)
                }
            }
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacks(progressPoll)
                    onProgress(1f)
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    handler.removeCallbacks(progressPoll)
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            ProcessingException(
                                "该音频无法转为 M4A/AAC：${exportException.readableMessage()}",
                                exportException,
                            ),
                        )
                    }
                }
            }
            transformer = Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()
            continuation.invokeOnCancellation {
                handler.removeCallbacks(progressPoll)
                transformer.cancel()
                outputFile.delete()
            }

            val mediaItem = MediaItem.Builder()
                .setUri(inputUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(removeDurationUs / 1_000L)
                        .build(),
                )
                .build()
            val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                .setRemoveVideo(true)
                .build()
            try {
                transformer.start(editedMediaItem, outputFile.absolutePath)
                handler.post(progressPoll)
            } catch (error: Exception) {
                handler.removeCallbacks(progressPoll)
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        ProcessingException("无法启动音频转换：${error.readableMessage()}", error),
                    )
                }
            }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 200L
    }
}
