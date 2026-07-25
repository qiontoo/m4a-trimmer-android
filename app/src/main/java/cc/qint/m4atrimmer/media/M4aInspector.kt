package cc.qint.m4atrimmer.media

import android.content.ContentResolver
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import cc.qint.m4atrimmer.model.AudioInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.io.FileNotFoundException
import java.io.IOException

class M4aInspector(private val resolver: ContentResolver) {
    suspend fun inspect(uri: Uri, grantedFlags: Int): AudioInfo = withContext(Dispatchers.IO) {
        val metadata = queryMetadata(uri)
        val extension = metadata.name.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase(Locale.ROOT)
        if (extension != "m4a") {
            throw ProcessingException("请选择扩展名为 .m4a 的 AAC 音频文件")
        }

        val extractor = MediaExtractor()
        try {
            extractor.setSource(resolver, uri)
            val track = extractor.findAacTrack()
            val format = extractor.getTrackFormat(track.index)
            val durationUs = format.getLongOrZero(MediaFormat.KEY_DURATION)
            if (durationUs <= 0L) throw ProcessingException("无法读取音频总时长")

            val replacement = checkReplacementSupport(uri, grantedFlags)
            AudioInfo(
                uri = uri,
                displayName = metadata.name,
                sizeBytes = metadata.size,
                durationUs = durationUs,
                mimeType = track.mimeType,
                codecLabel = "AAC（无损流复制）",
                sampleRate = format.getIntOrNull(MediaFormat.KEY_SAMPLE_RATE),
                channelCount = format.getIntOrNull(MediaFormat.KEY_CHANNEL_COUNT),
                canReplace = replacement.first,
                replaceUnavailableReason = replacement.second,
            )
        } catch (error: ProcessingException) {
            throw error
        } catch (error: Exception) {
            throw ProcessingException("无法读取该 M4A 文件：${error.readableMessage()}", error)
        } finally {
            extractor.release()
        }
    }

    private fun queryMetadata(uri: Uri): Metadata {
        var name: String? = null
        var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
        return Metadata(name ?: "未命名音频.m4a", size)
    }

    private fun checkReplacementSupport(uri: Uri, selectionFlags: Int): Pair<Boolean, String?> {
        val persistedWrite = resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        val hasWriteGrant = selectionFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0 || persistedWrite
        if (!hasWriteGrant) return false to "存储提供方没有授予原文件写入权限，只能另存为新文件"

        val flags = runCatching {
            resolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getInt(index) else null
                } else null
            }
        }.getOrNull()
        if (flags != null && flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE == 0) {
            return false to "所选存储位置明确禁止修改原文件，只能另存为新文件"
        }

        val writable = runCatching { resolver.openFileDescriptor(uri, "rw")?.use { true } ?: false }
            .getOrDefault(false)
        return if (writable) true to null
        else false to "无法以可写方式打开原文件，只能另存为新文件"
    }

    private data class Metadata(val name: String, val size: Long?)
}

internal fun Throwable.readableMessage(): String = when (this) {
    is SecurityException -> "没有访问该文件的权限"
    is FileNotFoundException -> "文件不存在或已被移动"
    is IOException -> "文件读写失败"
    is IllegalArgumentException -> "文件格式或参数无效"
    is IllegalStateException -> "系统媒体组件状态异常"
    else -> "系统媒体组件无法处理该文件"
}
