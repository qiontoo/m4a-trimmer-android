package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.abs

data class VerificationResult(val durationUs: Long, val decodedToEnd: Boolean)

class AudioVerifier(private val resolver: ContentResolver) {
    suspend fun verify(file: File, expectedDurationUs: Long): VerificationResult =
        verifyInternal({ setSource(file) }, expectedDurationUs)

    suspend fun verify(uri: Uri, expectedDurationUs: Long): VerificationResult =
        verifyInternal({ setSource(resolver, uri) }, expectedDurationUs)

    private suspend fun verifyInternal(
        configureSource: MediaExtractor.() -> Unit,
        expectedDurationUs: Long,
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

            while (!outputEnded) {
                currentCoroutineContext().ensureActive()
                var madeProgress = false

                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                    if (inputIndex >= 0) {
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

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                if (outputIndex >= 0) {
                    if (bufferInfo.size > 0) {
                        lastDecodedPresentationUs = maxOf(
                            lastDecodedPresentationUs,
                            bufferInfo.presentationTimeUs,
                        )
                    }
                    outputEnded = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                    madeProgress = true
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    madeProgress = true
                }

                idleIterations = if (madeProgress) 0 else idleIterations + 1
                if (idleIterations > MAX_IDLE_ITERATIONS) {
                    throw ProcessingException("完整解码验证超时")
                }
            }

            val actualDurationUs = declaredDurationUs.takeIf { it > 0L }
                ?: lastDecodedPresentationUs
            if (actualDurationUs <= 0L) throw ProcessingException("验证结果没有有效音频时长")
            if (abs(actualDurationUs - expectedDurationUs) > DURATION_TOLERANCE_US) {
                throw ProcessingException(
                    "输出时长与预计值不一致（误差超过 1 秒）",
                )
            }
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

    companion object {
        const val DURATION_TOLERANCE_US = 1_000_000L
        private const val DEQUEUE_TIMEOUT_US = 10_000L
        private const val MAX_IDLE_ITERATIONS = 1_000
    }
}
