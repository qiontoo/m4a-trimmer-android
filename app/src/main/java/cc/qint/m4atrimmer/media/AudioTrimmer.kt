package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import cc.qint.m4atrimmer.model.AudioProcessingKind
import java.io.File

class AudioTrimmer(
    resolver: ContentResolver,
    context: Context,
) {
    private val aacTrimmer = M4aTrimmer(resolver)
    private val mp3Trimmer = Mp3Trimmer(resolver)
    private val transcodingTrimmer = TranscodingTrimmer(context)

    suspend fun trim(
        inputUri: Uri,
        outputFile: File,
        processingKind: AudioProcessingKind,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        when (processingKind) {
            AudioProcessingKind.AAC_STREAM_COPY ->
                aacTrimmer.trim(inputUri, outputFile, removeDurationUs, onProgress)
            AudioProcessingKind.MP3_STREAM_COPY ->
                mp3Trimmer.trim(inputUri, outputFile, removeDurationUs, onProgress)
            AudioProcessingKind.TRANSCODE_TO_M4A ->
                transcodingTrimmer.trim(inputUri, outputFile, removeDurationUs, onProgress)
        }
    }

    suspend fun trim(
        inputFile: File,
        outputFile: File,
        processingKind: AudioProcessingKind,
        removeDurationUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        when (processingKind) {
            AudioProcessingKind.AAC_STREAM_COPY ->
                aacTrimmer.trim(inputFile, outputFile, removeDurationUs, onProgress)
            AudioProcessingKind.MP3_STREAM_COPY ->
                mp3Trimmer.trim(inputFile, outputFile, removeDurationUs, onProgress)
            AudioProcessingKind.TRANSCODE_TO_M4A ->
                throw ProcessingException("转码格式不支持替换原文件")
        }
    }
}
