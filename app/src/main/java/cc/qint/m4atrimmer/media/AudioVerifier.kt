package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

data class VerificationResult(val durationUs: Long, val decodedToEnd: Boolean)

class AudioVerifier(private val resolver: ContentResolver) {
    suspend fun verify(
        file: File,
        expectedDurationUs: Long,
        onProgress: (Float) -> Unit = {},
    ): VerificationResult = verifyInternal({ setSource(file) }, expectedDurationUs, onProgress)

    suspend fun verify(
        uri: Uri,
        expectedDurationUs: Long,
        onProgress: (Float) -> Unit = {},
    ): VerificationResult = verifyInternal({ setSource(resolver, uri) }, expectedDurationUs, onProgress)

    suspend fun verifyExactCopy(
        uri: Uri,
        expectedDurationUs: Long,
        expectedSizeBytes: Long,
        expectedSha256: ByteArray,
        onProgress: (Float) -> Unit,
    ): VerificationResult {
        onProgress(0f)
        val actualSha256 = hashUri(uri, expectedSizeBytes, onProgress)
        if (!MessageDigest.isEqual(actualSha256, expectedSha256)) {
            throw ProcessingException("最终文件与已验证的裁剪结果不一致")
        }

        val extractor = MediaExtractor()
        try {
            extractor.setSource(resolver, uri)
            val track = extractor.findAudioTrack()
            val durationUs = track.durationUs
            validateDuration(durationUs, expectedDurationUs)
            onProgress(1f)
            return VerificationResult(durationUs, decodedToEnd = true)
        } catch (error: ProcessingException) {
            throw error
        } catch (error: Exception) {
            throw ProcessingException("最终文件读取验证失败：${error.readableMessage()}", error)
        } finally {
            extractor.release()
        }
    }

    private suspend fun verifyInternal(
        configureSource: MediaExtractor.() -> Unit,
        expectedDurationUs: Long,
        onProgress: (Float) -> Unit,
    ): VerificationResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.configureSource()
            val track = extractor.findAudioTrack()
            val format = extractor.getTrackFormat(track.index)
            val declaredDurationUs = format.getLongOrZero(MediaFormat.KEY_DURATION)
            extractor.selectTrack(track.index)

            codec = MediaCodec.createDecoderByType(track.mimeType)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var lastDecodedPresentationUs = 0L
            var idleIterations = 0
            var lastReportedPercent = -1
            val progressDurationUs = declaredDurationUs.takeIf { it > 0L } ?: expectedDurationUs
            fun reportProgress(fraction: Float) {
                val safeFraction = fraction.coerceIn(0f, 1f)
                val percent = (safeFraction * 100).toInt()
                if (percent != lastReportedPercent) {
                    lastReportedPercent = percent
                    onProgress(safeFraction)
                }
            }
            reportProgress(0f)

            while (!outputEnded) {
                currentCoroutineContext().ensureActive()
                var madeProgress = false

                while (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(0L)
                    if (inputIndex < 0) break
                    run {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw ProcessingException("音频解码器没有提供输入缓冲区")
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                sampleSize,
                                extractor.sampleTime,
                                extractorFlagsToCodecFlags(extractor.sampleFlags),
                            )
                            extractor.advance()
                        }
                        madeProgress = true
                    }
                }

                while (true) {
                    val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0L)
                    if (outputIndex >= 0) {
                        if (bufferInfo.size > 0) {
                            lastDecodedPresentationUs = maxOf(
                                lastDecodedPresentationUs,
                                bufferInfo.presentationTimeUs,
                            )
                            reportProgress(
                                lastDecodedPresentationUs.toFloat() / progressDurationUs.coerceAtLeast(1L),
                            )
                        }
                        outputEnded = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                        madeProgress = true
                        if (outputEnded) break
                    } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        madeProgress = true
                    } else {
                        break
                    }
                }

                if (!madeProgress && !outputEnded) {
                    val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                    if (outputIndex >= 0) {
                        if (bufferInfo.size > 0) {
                            lastDecodedPresentationUs = maxOf(
                                lastDecodedPresentationUs,
                                bufferInfo.presentationTimeUs,
                            )
                            reportProgress(
                                lastDecodedPresentationUs.toFloat() / progressDurationUs.coerceAtLeast(1L),
                            )
                        }
                        outputEnded = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                        madeProgress = true
                    } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        madeProgress = true
                    }
                }
                idleIterations = if (madeProgress) 0 else idleIterations + 1
                if (idleIterations > MAX_IDLE_ITERATIONS) {
                    throw ProcessingException("完整解码验证超时")
                }
            }

            val actualDurationUs = declaredDurationUs.takeIf { it > 0L }
                ?: lastDecodedPresentationUs
            validateDuration(actualDurationUs, expectedDurationUs)
            reportProgress(1f)
            return VerificationResult(actualDurationUs, decodedToEnd = true)
        } catch (error: ProcessingException) {
            throw error
        } catch (error: Exception) {
            throw ProcessingException("音频完整解码验证失败：${error.readableMessage()}", error)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private suspend fun hashUri(
        uri: Uri,
        expectedSizeBytes: Long,
        onProgress: (Float) -> Unit,
    ): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw ProcessingException("无法读取最终文件")
        val digest = MessageDigest.getInstance(SHA_256)
        val buffer = ByteArray(HASH_BUFFER_SIZE)
        var bytesRead = 0L
        input.use { source ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = source.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                bytesRead += count
                onProgress(
                    (bytesRead.toFloat() / expectedSizeBytes.coerceAtLeast(1L)).coerceIn(0f, 1f),
                )
            }
        }
        if (bytesRead != expectedSizeBytes) {
            throw ProcessingException("最终文件大小与已验证的裁剪结果不一致")
        }
        return digest.digest()
    }

    private fun validateDuration(actualDurationUs: Long, expectedDurationUs: Long) {
        if (actualDurationUs <= 0L) throw ProcessingException("验证结果没有有效音频时长")
        if (abs(actualDurationUs - expectedDurationUs) > DURATION_TOLERANCE_US) {
            throw ProcessingException("输出时长与预计值不一致（误差超过 1 秒）")
        }
    }

    companion object {
        const val DURATION_TOLERANCE_US = 1_000_000L
        private const val DEQUEUE_TIMEOUT_US = 2_000L
        private const val MAX_IDLE_ITERATIONS = 5_000
        private const val HASH_BUFFER_SIZE = 256 * 1024
        private const val SHA_256 = "SHA-256"
    }
}
