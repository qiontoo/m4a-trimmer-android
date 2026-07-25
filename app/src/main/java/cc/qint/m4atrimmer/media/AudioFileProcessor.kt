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
import java.security.MessageDigest
import kotlin.math.roundToInt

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
            onProgress(ProcessProgress(ProcessingStage.PREPARING, 0f))
            val reportTrimming = stageProgress(ProcessingStage.TRIMMING, onProgress)
            reportTrimming(0f)
            trimmer.trim(
                audioInfo.uri,
                temp,
                audioInfo.processingKind,
                removeDurationUs,
                onProgress = reportTrimming,
            )

            val reportTempVerification = stageProgress(ProcessingStage.VERIFYING_TEMP, onProgress)
            reportTempVerification(0f)
            verifier.verify(temp, expectedDurationUs, reportTempVerification)
            currentCoroutineContext().ensureActive()

            val reportWriting = stageProgress(ProcessingStage.WRITING_OUTPUT, onProgress)
            reportWriting(0f)
            val expectedSha256 = copyFileToUri(
                source = temp,
                uri = destinationUri,
                cancellable = true,
                calculateSha256 = true,
                onProgress = reportWriting,
            ) ?: throw ProcessingException("无法计算裁剪结果校验值")
            val reportFinalVerification = stageProgress(ProcessingStage.VERIFYING_FINAL, onProgress)
            reportFinalVerification(0f)
            val finalVerification = verifier.verifyExactCopy(
                uri = destinationUri,
                expectedDurationUs = expectedDurationUs,
                expectedSizeBytes = temp.length(),
                expectedSha256 = expectedSha256,
                onProgress = reportFinalVerification,
            )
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
            val reportBackup = stageProgress(ProcessingStage.BACKING_UP, onProgress)
            reportBackup(0f)
            copyUriToFile(audioInfo.uri, backup, reportBackup)

            val reportTrimming = stageProgress(ProcessingStage.TRIMMING, onProgress)
            reportTrimming(0f)
            trimmer.trim(
                backup,
                temp,
                audioInfo.processingKind,
                removeDurationUs,
                onProgress = reportTrimming,
            )
            val reportTempVerification = stageProgress(ProcessingStage.VERIFYING_TEMP, onProgress)
            reportTempVerification(0f)
            verifier.verify(temp, expectedDurationUs, reportTempVerification)
            currentCoroutineContext().ensureActive()
            val reportWriting = stageProgress(ProcessingStage.WRITING_ORIGINAL, onProgress)
            reportWriting(0f)
            currentCoroutineContext().ensureActive()

            withContext(NonCancellable) {
                try {
                    originalTouched = true
                    val expectedSha256 = copyFileToUri(
                        source = temp,
                        uri = audioInfo.uri,
                        cancellable = false,
                        calculateSha256 = true,
                        onProgress = reportWriting,
                    ) ?: throw ProcessingException("无法计算裁剪结果校验值")
                    val reportFinalVerification = stageProgress(ProcessingStage.VERIFYING_FINAL, onProgress)
                    reportFinalVerification(0f)
                    val finalVerification = verifier.verifyExactCopy(
                        uri = audioInfo.uri,
                        expectedDurationUs = expectedDurationUs,
                        expectedSizeBytes = temp.length(),
                        expectedSha256 = expectedSha256,
                        onProgress = reportFinalVerification,
                    )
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
                    val reportRestore = stageProgress(ProcessingStage.RESTORING, onProgress)
                    reportRestore(0f)
                    val restoreError = runCatching {
                        val backupSha256 = copyFileToUri(
                            source = backup,
                            uri = audioInfo.uri,
                            cancellable = false,
                            calculateSha256 = true,
                            onProgress = { fraction -> reportRestore(fraction * 0.75f) },
                        ) ?: throw ProcessingException("无法计算原文件备份校验值")
                        verifier.verifyExactCopy(
                            uri = audioInfo.uri,
                            expectedDurationUs = originalDurationUs,
                            expectedSizeBytes = backup.length(),
                            expectedSha256 = backupSha256,
                            onProgress = { fraction -> reportRestore(0.75f + fraction * 0.25f) },
                        )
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
                copyStream(
                    input = source,
                    output = destination,
                    totalBytes = length,
                    cancellable = true,
                    onProgress = onProgress,
                )
            }
        }
    }

    private suspend fun copyFileToUri(
        source: File,
        uri: Uri,
        cancellable: Boolean,
        calculateSha256: Boolean = false,
        onProgress: (Float) -> Unit,
    ): ByteArray? {
        val descriptor = try {
            resolver.openFileDescriptor(uri, "rwt")
        } catch (error: Exception) {
            throw ProcessingException("存储提供方不允许写入目标文件", error)
        } ?: throw ProcessingException("无法打开目标文件进行写入")
        val digest = if (calculateSha256) MessageDigest.getInstance(SHA_256) else null
        FileInputStream(source).use { input ->
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                copyStream(input, output, source.length(), cancellable, digest, onProgress)
                output.fd.sync()
            }
        }
        return digest?.digest()
    }

    private suspend fun copyStream(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        totalBytes: Long,
        cancellable: Boolean,
        digest: MessageDigest? = null,
        onProgress: (Float) -> Unit,
    ) {
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var copied = 0L
        while (true) {
            if (cancellable) currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            digest?.update(buffer, 0, count)
            copied += count
            if (totalBytes > 0L) onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
        }
        output.flush()
        onProgress(1f)
    }

    private fun stageProgress(
        stage: ProcessingStage,
        onProgress: (ProcessProgress) -> Unit,
    ): (Float) -> Unit {
        var lastPercent = -1
        return { fraction ->
            val percent = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
            if (percent != lastPercent) {
                lastPercent = percent
                onProgress(ProcessProgress(stage, percent / 100f))
            }
        }
    }

    private companion object {
        const val COPY_BUFFER_SIZE = 256 * 1024
        const val SHA_256 = "SHA-256"
    }
}
