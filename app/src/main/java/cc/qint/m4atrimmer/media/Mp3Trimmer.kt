package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

class Mp3Trimmer(private val resolver: ContentResolver) {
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
        try {
            extractor.configureSource()
            val track = extractor.findAudioTrack()
            if (track.mimeType != "audio/mpeg") throw ProcessingException("所选音轨不是 MP3 编码")
            val format = extractor.getTrackFormat(track.index)
            val totalDurationUs = format.getLongOrZero(MediaFormat.KEY_DURATION)
            if (removeDurationUs <= 0L || removeDurationUs >= totalDurationUs) {
                throw ProcessingException("删除时长必须大于 0 且小于音频总时长")
            }

            extractor.selectTrack(track.index)
            extractor.seekTo(removeDurationUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            while (extractor.sampleTime in 0 until removeDurationUs) extractor.advance()
            if (extractor.sampleTime < 0L) throw ProcessingException("裁剪点之后没有可保留的 MP3 帧")

            outputFile.parentFile?.mkdirs()
            val bufferSize = format.getIntOrNull(MediaFormat.KEY_MAX_INPUT_SIZE)
                ?.coerceIn(MIN_BUFFER_SIZE, MAX_BUFFER_SIZE)
                ?: MIN_BUFFER_SIZE
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val firstSampleUs = extractor.sampleTime
            var lastSampleUs = firstSampleUs
            var wroteFrames = false

            FileOutputStream(outputFile, false).channel.use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val sampleTime = extractor.sampleTime
                    if (sampleTime >= removeDurationUs) {
                        if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                            throw ProcessingException("不支持受 DRM 或其他方式加密的音频")
                        }
                        buffer.position(0)
                        buffer.limit(size)
                        while (buffer.hasRemaining()) output.write(buffer)
                        wroteFrames = true
                        lastSampleUs = sampleTime
                        val retainedDuration = (totalDurationUs - firstSampleUs).coerceAtLeast(1L)
                        onProgress(
                            ((sampleTime - firstSampleUs).toFloat() / retainedDuration)
                                .coerceIn(0f, 1f),
                        )
                    }
                    if (!extractor.advance()) break
                }
                output.force(true)
            }

            if (!wroteFrames) throw ProcessingException("裁剪结果没有 MP3 音频帧")
            onProgress(1f)
            return (lastSampleUs - firstSampleUs).coerceAtLeast(0L)
        } catch (error: ProcessingException) {
            throw error
        } catch (error: Exception) {
            throw ProcessingException("复制 MP3 音频帧失败：${error.readableMessage()}", error)
        } finally {
            extractor.release()
        }
    }

    private companion object {
        const val MIN_BUFFER_SIZE = 1024 * 1024
        const val MAX_BUFFER_SIZE = 16 * 1024 * 1024
    }
}
