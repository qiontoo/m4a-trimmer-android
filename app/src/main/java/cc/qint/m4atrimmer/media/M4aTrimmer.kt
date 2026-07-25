package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

class M4aTrimmer(private val resolver: ContentResolver) {
    suspend fun trim(
        inputUri: Uri,
        outputFile: File,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ): Long = trimInternal(
        configureSource = { setSource(resolver, inputUri) },
        outputFile = outputFile,
        removeDurationUs = removeDurationUs,
        onProgress = onProgress,
    )

    suspend fun trim(
        inputFile: File,
        outputFile: File,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ): Long = trimInternal(
        configureSource = { setSource(inputFile) },
        outputFile = outputFile,
        removeDurationUs = removeDurationUs,
        onProgress = onProgress,
    )

    private suspend fun trimInternal(
        configureSource: MediaExtractor.() -> Unit,
        outputFile: File,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ): Long {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.configureSource()
            val aacTrack = extractor.findAudioTrack()
            if (aacTrack.mimeType !in setOf("audio/mp4a-latm", "audio/aac")) {
                throw ProcessingException("所选音轨不是 AAC 编码")
            }
            val sourceFormat = extractor.getTrackFormat(aacTrack.index)
            val totalDurationUs = sourceFormat.getLongOrZero(MediaFormat.KEY_DURATION)
            if (removeDurationUs <= 0L || removeDurationUs >= totalDurationUs) {
                throw ProcessingException("删除时长必须大于 0 且小于音频总时长")
            }

            extractor.selectTrack(aacTrack.index)
            extractor.seekTo(removeDurationUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            while (extractor.sampleTime in 0 until removeDurationUs) extractor.advance()
            if (extractor.sampleTime < 0L) throw ProcessingException("裁剪点之后没有可保留的音频采样")

            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outputTrack = muxer.addTrack(sourceFormat)
            muxer.start()
            muxerStarted = true

            val bufferSize = sourceFormat.getIntOrNull(MediaFormat.KEY_MAX_INPUT_SIZE)
                ?.coerceIn(MIN_BUFFER_SIZE, MAX_BUFFER_SIZE)
                ?: MIN_BUFFER_SIZE
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            val firstSampleUs = extractor.sampleTime
            var lastOutputTimeUs = 0L
            var wroteSamples = false

            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime < removeDurationUs) {
                    extractor.advance()
                    continue
                }
                val outputTime = (sampleTime - firstSampleUs).coerceAtLeast(lastOutputTimeUs)
                info.set(0, size, outputTime, extractorFlagsToCodecFlags(extractor.sampleFlags))
                muxer.writeSampleData(outputTrack, buffer, info)
                wroteSamples = true
                lastOutputTimeUs = outputTime

                val retainedDuration = (totalDurationUs - firstSampleUs).coerceAtLeast(1L)
                onProgress((outputTime.toFloat() / retainedDuration).coerceIn(0f, 1f))
                if (!extractor.advance()) break
            }

            if (!wroteSamples) throw ProcessingException("裁剪结果没有音频采样")
            onProgress(1f)
            return lastOutputTimeUs
        } catch (error: ProcessingException) {
            throw error
        } catch (error: Exception) {
            throw ProcessingException("复制 AAC 音频流失败：${error.readableMessage()}", error)
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private companion object {
        const val MIN_BUFFER_SIZE = 1024 * 1024
        const val MAX_BUFFER_SIZE = 16 * 1024 * 1024
    }
}
