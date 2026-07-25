package cc.qint.m4atrimmer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import cc.qint.m4atrimmer.ui.MainViewModel
import cc.qint.m4atrimmer.ui.TrimmerScreen
import cc.qint.m4atrimmer.ui.theme.M4ATrimmerTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var pendingOutputName: String = "裁剪结果.m4a"
    private var pendingOutputMimeType: String = "audio/mp4"

    private val openDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uri = data.data ?: return@registerForActivityResult
        viewModel.selectAudio(uri, data.flags)
    }

    private val createDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uri = data.data ?: return@registerForActivityResult
        val flags = data.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        if (flags != 0) runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        viewModel.saveAsNew(uri, pendingOutputName)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingOutputName = savedInstanceState?.getString(STATE_OUTPUT_NAME) ?: pendingOutputName
        pendingOutputMimeType = savedInstanceState?.getString(STATE_OUTPUT_MIME) ?: pendingOutputMimeType
        setContent {
            M4ATrimmerTheme {
                TrimmerScreen(
                    viewModel = viewModel,
                    onChooseFile = ::launchOpenDocument,
                    onChooseDestination = ::launchCreateDocument,
                    onPlay = { uri, mimeType -> openExternal(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }) },
                    onShare = { uri, mimeType -> openExternal(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = android.content.ClipData.newRawUri("裁剪后的音频", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "分享裁剪后的音频")) },
                )
            }
        }
        handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_OUTPUT_NAME, pendingOutputName)
        outState.putString(STATE_OUTPUT_MIME, pendingOutputMimeType)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun launchOpenDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        openDocument.launch(intent)
    }

    private fun launchCreateDocument(outputName: String, outputMimeType: String) {
        pendingOutputName = outputName
        pendingOutputMimeType = outputMimeType
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = pendingOutputMimeType
            putExtra(Intent.EXTRA_TITLE, outputName)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        createDocument.launch(intent)
    }

    private fun handleIncomingIntent(incoming: Intent) {
        val uri = when (incoming.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> incoming.data
            Intent.ACTION_SEND -> incoming.streamUri()
            else -> null
        } ?: return
        viewModel.selectAudio(uri, incoming.flags)
    }

    @Suppress("DEPRECATION")
    private fun Intent.streamUri(): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    private fun openExternal(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "没有找到可处理该音频的系统应用", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(this, "无法打开系统应用：${error.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val STATE_OUTPUT_NAME = "output_name"
        const val STATE_OUTPUT_MIME = "output_mime"
    }
}
