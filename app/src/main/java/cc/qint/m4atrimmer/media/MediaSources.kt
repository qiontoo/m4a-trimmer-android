package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.media.MediaExtractor
import android.net.Uri
import java.io.File

internal fun MediaExtractor.setSource(resolver: ContentResolver, uri: Uri) {
    val descriptor = resolver.openAssetFileDescriptor(uri, "r")
        ?: throw ProcessingException("无法打开所选文件")
    descriptor.use { setDataSource(it) }
}

internal fun MediaExtractor.setSource(file: File) {
    setDataSource(file.absolutePath)
}

internal data class AacTrack(
    val index: Int,
    val mimeType: String,
    val durationUs: Long,
)

internal fun MediaExtractor.findAacTrack(): AacTrack {
    for (index in 0 until trackCount) {
        val format = getTrackFormat(index)
        val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
        if (mime == "audio/mp4a-latm" || mime == "audio/aac") {
            return AacTrack(
                index = index,
                mimeType = mime,
                durationUs = format.getLongOrZero(android.media.MediaFormat.KEY_DURATION),
            )
        }
    }
    throw ProcessingException("文件中没有找到受支持的 AAC 音频轨道")
}

internal fun android.media.MediaFormat.getLongOrZero(key: String): Long =
    if (containsKey(key)) getLong(key) else 0L

internal fun android.media.MediaFormat.getIntOrNull(key: String): Int? =
    if (containsKey(key)) getInteger(key) else null

internal fun extractorFlagsToCodecFlags(flags: Int): Int {
    if (flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
        throw ProcessingException("不支持受 DRM 或其他方式加密的音频")
    }
    var codecFlags = 0
    if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
        codecFlags = codecFlags or android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
    }
    if (flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
        codecFlags = codecFlags or android.media.MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
    }
    return codecFlags
}

class ProcessingException(message: String, cause: Throwable? = null) : Exception(message, cause)
