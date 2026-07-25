package cc.qint.m4atrimmer.media

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.qint.m4atrimmer.model.ProcessingStage
import cc.qint.m4atrimmer.model.AudioInfo
import cc.qint.m4atrimmer.model.AudioProcessingKind
import cc.qint.m4atrimmer.model.ProcessProgress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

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
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir, context)
            val updates = mutableListOf<ProcessProgress>()

            val result = processor.saveAsNew(
                audioInfo = audioInfo(source, AudioProcessingKind.AAC_STREAM_COPY, "m4a", "audio/mp4"),
                destinationUri = uriFor(output),
                outputName = output.name,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { updates += it }

            assertFalse(result.replacedOriginal)
            assertTrue(output.length() > 0L)
            val stages = updates.map { it.stage }
            assertTrue(stages.contains(ProcessingStage.TRIMMING))
            assertTrue(stages.contains(ProcessingStage.VERIFYING_FINAL))
            assertDeterminateProgress(updates, ProcessingStage.VERIFYING_TEMP)
            assertDeterminateProgress(updates, ProcessingStage.VERIFYING_FINAL)
            AudioVerifier(context.contentResolver).verify(uriFor(output), 4_000_000L)
        }
    }

    @Test
    fun replacesOriginalOnlyAfterVerifiedTemporaryOutput() {
        runBlocking {
            val source = copyFixture("replace-source.m4a")
            val originalLength = source.length()
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir, context)
            val updates = mutableListOf<ProcessProgress>()

            val result = processor.replaceOriginal(
                audioInfo = audioInfo(source, AudioProcessingKind.AAC_STREAM_COPY, "m4a", "audio/mp4"),
                originalDurationUs = 6_000_000L,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { updates += it }

            assertTrue(result.replacedOriginal)
            assertTrue(source.length() in 1 until originalLength)
            val stages = updates.map { it.stage }
            assertTrue(stages.indexOf(ProcessingStage.VERIFYING_TEMP) < stages.indexOf(ProcessingStage.WRITING_ORIGINAL))
            assertTrue(stages.contains(ProcessingStage.VERIFYING_FINAL))
            assertDeterminateProgress(updates, ProcessingStage.VERIFYING_TEMP)
            assertDeterminateProgress(updates, ProcessingStage.VERIFYING_FINAL)
            assertFalse(context.cacheDir.listFiles().orEmpty().any { it.name.startsWith("original-backup-") })
            AudioVerifier(context.contentResolver).verify(uriFor(source), 4_000_000L)
        }
    }

    @Test
    fun rejectsFinalFileWhenBytesDifferFromVerifiedResult() {
        runBlocking {
            val verified = copyFixture("checksum-verified.m4a")
            val finalFile = copyFixture("checksum-final.m4a")
            val expectedSha256 = MessageDigest.getInstance("SHA-256").digest(verified.readBytes())
            RandomAccessFile(finalFile, "rw").use { file ->
                file.seek(finalFile.length() - 1L)
                val original = file.readByte().toInt()
                file.seek(finalFile.length() - 1L)
                file.writeByte(original xor 0x01)
            }

            val error = runCatching {
                AudioVerifier(context.contentResolver).verifyExactCopy(
                    uri = uriFor(finalFile),
                    expectedDurationUs = 6_000_000L,
                    expectedSizeBytes = verified.length(),
                    expectedSha256 = expectedSha256,
                ) { }
            }.exceptionOrNull()

            assertTrue(error is ProcessingException)
            assertTrue(error?.message?.contains("不一致") == true)
        }
    }

    @Test
    fun trimsMp3ByCopyingCompressedFrames() {
        runBlocking {
            val source = copyFixture("test-tone-6s.mp3", "mp3-source.mp3")
            val output = File(context.cacheDir, "mp3-output.mp3").apply {
                delete()
                createNewFile()
            }
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir, context)

            val result = processor.saveAsNew(
                audioInfo = audioInfo(source, AudioProcessingKind.MP3_STREAM_COPY, "mp3", "audio/mpeg"),
                destinationUri = uriFor(output),
                outputName = output.name,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { }

            assertFalse(result.replacedOriginal)
            assertTrue(output.length() in 1 until source.length())
            AudioVerifier(context.contentResolver).verify(uriFor(output), 4_000_000L)
        }
    }

    @Test
    fun transcodesWavToTrimmedM4a() {
        runBlocking {
            val source = copyFixture("test-tone-6s.wav", "wav-source.wav")
            val output = File(context.cacheDir, "wav-output.m4a").apply {
                delete()
                createNewFile()
            }
            val processor = AudioFileProcessor(context.contentResolver, context.cacheDir, context)

            val result = processor.saveAsNew(
                audioInfo = audioInfo(source, AudioProcessingKind.TRANSCODE_TO_M4A, "m4a", "audio/mp4"),
                destinationUri = uriFor(output),
                outputName = output.name,
                removeDurationUs = 2_000_000L,
                expectedDurationUs = 4_000_000L,
            ) { }

            assertFalse(result.replacedOriginal)
            assertTrue(output.length() > 0L)
            AudioVerifier(context.contentResolver).verify(uriFor(output), 4_000_000L)
        }
    }

    @Test
    fun detectsMp3AndWavProcessingPlans() {
        runBlocking {
            val inspector = M4aInspector(context.contentResolver)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val mp3 = copyFixture("test-tone-6s.mp3", "inspect-source.mp3")
            val wav = copyFixture("test-tone-6s.wav", "inspect-source.wav")

            val mp3Info = inspector.inspect(uriFor(mp3), flags)
            val wavInfo = inspector.inspect(uriFor(wav), flags)

            assertEquals(AudioProcessingKind.MP3_STREAM_COPY, mp3Info.processingKind)
            assertEquals("mp3", mp3Info.outputExtension)
            assertTrue(mp3Info.canReplace)
            assertEquals(AudioProcessingKind.TRANSCODE_TO_M4A, wavInfo.processingKind)
            assertEquals("m4a", wavInfo.outputExtension)
            assertFalse(wavInfo.canReplace)
        }
    }

    @Test
    fun exposesViewAndShareEntryPointsForAudio() {
        val packageManager = context.packageManager
        val audioUri = uriFor(copyFixture("test-tone-6s.mp3", "intent-source.mp3"))
        listOf(Intent.ACTION_VIEW, Intent.ACTION_EDIT, Intent.ACTION_SEND).forEach { action ->
            val intent = Intent(action).apply {
                if (action == Intent.ACTION_SEND) {
                    type = "audio/mpeg"
                } else {
                    setDataAndType(audioUri, "audio/mpeg")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val matches = packageManager.queryIntentActivities(
                intent,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
            )
            assertTrue(
                "Missing manifest entry point for $action",
                matches.any { it.activityInfo.packageName == context.packageName },
            )
        }
    }

    private fun copyFixture(name: String): File = copyFixture("test-tone-6s.m4a", name)

    private fun copyFixture(assetName: String, targetName: String): File {
        val target = File(context.cacheDir, targetName)
        testContext.assets.open(assetName).use { input ->
            target.outputStream().use(input::copyTo)
        }
        return target
    }

    private fun audioInfo(
        source: File,
        kind: AudioProcessingKind,
        outputExtension: String,
        outputMimeType: String,
    ) = AudioInfo(
        uri = uriFor(source),
        displayName = source.name,
        sizeBytes = source.length(),
        durationUs = 6_000_000L,
        mimeType = if (kind == AudioProcessingKind.MP3_STREAM_COPY) "audio/mpeg" else "audio/mp4a-latm",
        codecLabel = kind.name,
        sampleRate = 44_100,
        channelCount = 1,
        processingKind = kind,
        outputExtension = outputExtension,
        outputMimeType = outputMimeType,
        canReplace = kind != AudioProcessingKind.TRANSCODE_TO_M4A,
    )

    private fun assertDeterminateProgress(
        updates: List<ProcessProgress>,
        stage: ProcessingStage,
    ) {
        val values = updates.filter { it.stage == stage }.map { it.fraction }
        assertTrue("Missing progress for $stage", values.isNotEmpty())
        assertTrue("Invalid progress for $stage", values.all { it in 0f..1f })
        assertEquals(0f, values.first(), 0.001f)
        assertEquals(1f, values.last(), 0.001f)
    }

    private fun uriFor(file: File) = FileProvider.getUriForFile(context, authority, file).also {
        context.grantUriPermission(
            context.packageName,
            it,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
}
