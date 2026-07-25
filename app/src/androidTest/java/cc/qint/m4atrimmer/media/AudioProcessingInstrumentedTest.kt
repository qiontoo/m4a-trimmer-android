package cc.qint.m4atrimmer.media

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.qint.m4atrimmer.model.ProcessingStage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AudioProcessingInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val testContext = InstrumentationRegistry.getInstrumentation().context
    private val authority = "${context.packageName}.files"

    @Test
    fun trimsAndSavesAsNewWithFullDecodeVerification() {
        runBlocking {
            val source = copyFixture("save-source.m4a")
            val output = File(context.cacheDir, "save-output.m4a").apply {
                delete()
                createNewFile()
            }
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir)
            val stages = mutableListOf<ProcessingStage>()

            val result = processor.saveAsNew(
                sourceUri = uriFor(source),
                destinationUri = uriFor(output),
                outputName = output.name,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { stages += it.stage }

            assertFalse(result.replacedOriginal)
            assertTrue(output.length() > 0L)
            assertTrue(stages.contains(ProcessingStage.TRIMMING))
            assertTrue(stages.contains(ProcessingStage.VERIFYING_FINAL))
            AudioVerifier(context.contentResolver).verify(uriFor(output), 4_000_000L)
        }
    }

    @Test
    fun replacesOriginalOnlyAfterVerifiedTemporaryOutput() {
        runBlocking {
            val source = copyFixture("replace-source.m4a")
            val originalLength = source.length()
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir)
            val stages = mutableListOf<ProcessingStage>()

            val result = processor.replaceOriginal(
                sourceUri = uriFor(source),
                sourceName = source.name,
                originalDurationUs = 6_000_000L,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { stages += it.stage }

            assertTrue(result.replacedOriginal)
            assertTrue(source.length() in 1 until originalLength)
            assertTrue(stages.indexOf(ProcessingStage.VERIFYING_TEMP) < stages.indexOf(ProcessingStage.WRITING_ORIGINAL))
            assertTrue(stages.contains(ProcessingStage.VERIFYING_FINAL))
            assertFalse(context.cacheDir.listFiles().orEmpty().any { it.name.startsWith("original-backup-") })
            AudioVerifier(context.contentResolver).verify(uriFor(source), 4_000_000L)
        }
    }

    private fun copyFixture(name: String): File {
        val target = File(context.cacheDir, name)
        testContext.assets.open("test-tone-6s.m4a").use { input ->
            target.outputStream().use(input::copyTo)
        }
        return target
    }

    private fun uriFor(file: File) = FileProvider.getUriForFile(context, authority, file).also {
        context.grantUriPermission(
            context.packageName,
            it,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
}
