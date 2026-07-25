package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import cc.qint.m4atrimmer.model.ProcessProgress
import cc.qint.m4atrimmer.model.ProcessResult
import cc.qint.m4atrimmer.model.ProcessingStage
import cc.qint.m4atrimmer.model.AudioInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class AudioFileProcessor(
    private val resolver: ContentResolver,
    private val cacheDir: File,
    context: Context,
    private val trimmer: AudioTrimmer = AudioTrimmer(resolver, context),
    private val verifier: AudioVerifier = AudioVerifier(resolver),
) {
    suspend fun saveAsNew(
        audioInfo: AudioInfo,
        destinationUri: Uri,
        outputName: String,
        removeDurationUs: Long,
        expectedDurationUs: Long,
        onProgress: (ProcessProgress) -> Unit,
    ): ProcessResult = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("trimmed-", ".${audioInfo.outputExtension}", cacheDir)
        var completed = false
        try {
            onProgress(ProcessProgress(ProcessingStage.PREPARING, null))
            onProgress(ProcessProgress(ProcessingStage.TRIMMING, 0f))
            trimmer.trim(
                audioInfo.uri,
                temp,
                audioInfo.processingKind,
                removeDurationUs,
            ) { fraction ->
                onProgress(ProcessProgress(ProcessingStage.TRIMMING, fraction))
            }

            onProgress(ProcessProgress(ProcessingStage.VERIFYING_TEMP, null))
            verifier.verify(temp, expectedDurationUs)
            currentCoroutineContext().ensureActive()

            onProgress(ProcessProgress(ProcessingStage.WRITING_OUTPUT, 0f))
            copyFileToUri(temp, destinationUri, cancellable = true) { fraction ->
                onProgress(ProcessProgress(ProcessingStage.WRITING_OUTPUT, fraction))
            }
            onProgress(ProcessProgress(ProcessingStage.VERIFYING_FINAL, null))
            val finalVerification = verifier.verify(destinationUri, expectedDurationUs)
            completed = true
            ProcessResult(
                destinationUri,
                outputName,
                finalVerification.durationUs,
                audioInfo.outputMimeType,
                false,
            )
        } catch (error: Exception) {
            if (!completed) runCatching { resolver.delete(destinationUri, null, null) }
            if (error is ProcessingException) throw error
            throw ProcessingException("另存为新文件失败：${error.readableMessage()}", error)
        } finally {
            temp.delete()
        }
    }

    suspend fun replaceOriginal(
        audioInfo: AudioInfo,
        originalDurationUs: Long,
        removeDurationUs: Long,
        expectedDurationUs: Long,
        onProgress: (ProcessProgress) -> Unit,
    ): ProcessResult = withContext(Dispatchers.IO) {
        val backup = File.createTempFile("original-backup-", ".${audioInfo.outputExtension}", cacheDir)
        val temp = File.createTempFile("trimmed-", ".${audioInfo.outputExtension}", cacheDir)
        var finalVerified = false
        var originalTouched = false
        try {
            onProgress(ProcessProgress(ProcessingStage.BACKING_UP, 0f))
            copyUriToFile(audioInfo.uri, backup) { fraction ->
                onProgress(ProcessProgress(ProcessingStage.BACKING_UP, fraction))
            }

            onProgress(ProcessProgress(ProcessingStage.TRIMMING, 0f))
            trimmer.trim(
                backup,
                temp,
                audioInfo.processingKind,
                removeDurationUs,
            ) { fraction ->
                onProgress(ProcessProgress(ProcessingStage.TRIMMING, fraction))
            }
            onProgress(ProcessProgress(ProcessingStage.VERIFYING_TEMP, null))
            verifier.verify(temp, expectedDurationUs)
            currentCoroutineContext().ensureActive()
            onProgress(ProcessProgress(ProcessingStage.WRITING_ORIGINAL, 0f))
            currentCoroutineContext().ensureActive()

            withContext(NonCancellable) {
                try {
                    originalTouched = true
                    copyFileToUri(temp, audioInfo.uri, cancellable = false) { fraction ->
                        onProgress(ProcessProgress(ProcessingStage.WRITING_ORIGINAL, fraction))
                    }
                    onProgress(ProcessProgress(ProcessingStage.VERIFYING_FINAL, null))
                    val finalVerification = verifier.verify(audioInfo.uri, expectedDurationUs)
                    finalVerified = true
                    backup.delete()
                    ProcessResult(
                        audioInfo.uri,
                        audioInfo.displayName,
                        finalVerification.durationUs,
                        audioInfo.outputMimeType,
                        true,
                    )
                } catch (writeError: Exception) {
                    onProgress(ProcessProgress(ProcessingStage.RESTORING, null))
                    val restoreError = runCatching {
                        copyFileToUri(backup, audioInfo.uri, cancellable = false) { }
                        verifier.verify(audioInfo.uri, originalDurationUs)
                    }.exceptionOrNull()
                    if (restoreError == null) {
                        backup.delete()
                        throw ProcessingException(
                            "写回或最终验证失败，已恢复原文件：${writeError.readableMessage()}",
                            writeError,
                        )
                    }
                    throw ProcessingException(
                        "写回失败且自动恢复未能通过验证。缓存备份已保留，请勿继续修改原文件。" +
                            "写回错误：${writeError.readableMessage()}；恢复错误：${restoreError.readableMessage()}",
                        writeError,
                    )
                }
            }
        } catch (error: Exception) {
            if (error is ProcessingException) throw error
            throw ProcessingException("替换原文件失败：${error.readableMessage()}", error)
        } finally {
            temp.delete()
            if (finalVerified || !originalTouched) backup.delete()
        }
    }

    private suspend fun copyUriToFile(uri: Uri, target: File, onProgress: (Float) -> Unit) {
        val length = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val input = resolver.openInputStream(uri) ?: throw ProcessingException("无法读取原文件")
        input.use { source ->
            FileOutputStream(target, false).use { destination ->
                copyStream(source, destination, length, cancellable = true, onProgress)
            }
        }
    }

    private suspend fun copyFileToUri(
        source: File,
        uri: Uri,
        cancellable: Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val descriptor = try {
            resolver.openFileDescriptor(uri, "rwt")
        } catch (error: Exception) {
            throw ProcessingException("存储提供方不允许写入目标文件", error)
        } ?: throw ProcessingException("无法打开目标文件进行写入")
        FileInputStream(source).use { input ->
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                copyStream(input, output, source.length(), cancellable, onProgress)
                output.fd.sync()
            }
        }
    }

    private suspend fun copyStream(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        totalBytes: Long,
        cancellable: Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var copied = 0L
        while (true) {
            if (cancellable) currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            copied += count
            if (totalBytes > 0L) onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
        }
        output.flush()
        onProgress(1f)
    }
}
