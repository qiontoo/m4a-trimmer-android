package cc.qint.m4atrimmer

import android.content.ActivityNotFoundException
import android.content.Intent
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
        setContent {
            M4ATrimmerTheme {
                TrimmerScreen(
                    viewModel = viewModel,
                    onChooseFile = ::launchOpenDocument,
                    onChooseDestination = ::launchCreateDocument,
                    onPlay = { uri -> openExternal(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "audio/mp4")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }) },
                    onShare = { uri -> openExternal(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "audio/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "分享裁剪后的音频")) },
                )
            }
        }
    }

    private fun launchOpenDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/mp4", "audio/x-m4a", "audio/aac"))
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        openDocument.launch(intent)
    }

    private fun launchCreateDocument(outputName: String) {
        pendingOutputName = outputName
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/mp4"
            putExtra(Intent.EXTRA_TITLE, outputName)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        createDocument.launch(intent)
    }

    private fun openExternal(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "没有找到可处理该音频的系统应用", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(this, "无法打开系统应用：${error.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }
}
