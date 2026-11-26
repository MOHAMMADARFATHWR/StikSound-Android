package com.example

import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.CropConfig
import com.example.domain.model.DurationPreset
import com.example.domain.model.ImageAsset
import com.example.domain.model.MediaValidationConstants
import com.example.domain.model.ValidationResult
import com.example.domain.validation.MediaValidator
import com.example.domain.validation.MyInstantsUrlValidator
import com.example.domain.validation.UrlValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StikSoundValidationTest {

    @Test
    fun outputDimension_capsAt512AndRoundsToEven() {
        assertEquals(512, ImageAsset.computeEvenOutputDimension(1920, 1080))
        assertEquals(300, ImageAsset.computeEvenOutputDimension(301, 500))
        assertEquals(510, ImageAsset.computeEvenOutputDimension(511, 511))
        assertEquals(2, ImageAsset.computeEvenOutputDimension(1, 1))
    }

    @Test
    fun cropConfig_computesCenteredAndPannedSquareRects() {
        val centered = CropConfig.Centered.toSourceSquareRect(1200, 800)
        assertEquals(200, centered.left)
        assertEquals(0, centered.top)
        assertEquals(800, centered.size)

        val rightEdge = CropConfig(1f, 0.5f).toSourceSquareRect(1200, 800)
        assertEquals(400, rightEdge.left)
        assertEquals(0, rightEdge.top)
        assertEquals(800, rightEdge.size)
    }

    @Test
    fun audioTrimConfig_enforcesMinAndPresetLimits() {
        val trim5s = AudioTrimConfig(startMs = 2_000L, endMs = 15_000L, preset = DurationPreset.FIVE_SECONDS)
            .normalized(totalAudioDurationMs = 30_000L)
        assertEquals(2_000L, trim5s.startMs)
        assertEquals(7_000L, trim5s.endMs)

        val tooShort = AudioTrimConfig(startMs = 1_000L, endMs = 1_010L, preset = DurationPreset.TEN_SECONDS)
            .normalized(totalAudioDurationMs = 10_000L)
        assertEquals(MediaValidationConstants.MIN_TRIM_DURATION_MS, tooShort.durationMs)
    }

    @Test
    fun myInstantsUrlValidator_allowsOnlyHttpsMyInstantsHosts() {
        val validPage = MyInstantsUrlValidator.validateUserInputUrl(
            "https://www.myinstants.com/en/instant/vine-boom-sound/"
        )
        assertTrue(validPage is UrlValidationResult.Valid)

        val validMp3 = MyInstantsUrlValidator.validateUserInputUrl(
            "https://myinstants.com/media/sounds/vine-boom.mp3"
        )
        assertTrue(validMp3 is UrlValidationResult.Valid && validMp3.isDirectMp3)

        assertTrue(
            MyInstantsUrlValidator.validateUserInputUrl("http://www.myinstants.com/en/instant/test/")
                is UrlValidationResult.Invalid
        )
        assertTrue(
            MyInstantsUrlValidator.validateUserInputUrl("https://evil.example.com/media/sounds/a.mp3")
                is UrlValidationResult.Invalid
        )
        assertTrue(
            MyInstantsUrlValidator.validateUserInputUrl("https://127.0.0.1/media/sounds/a.mp3")
                is UrlValidationResult.Invalid
        )
        assertTrue(
            MyInstantsUrlValidator.validateUserInputUrl("https://user:pass@myinstants.com/en/instant/a/")
                is UrlValidationResult.Invalid
        )
    }

    @Test
    fun myInstantsUrlValidator_extractsMp3FromInstantPageHtml() {
        val html = """
            <html><body>
            <button onclick="play('/media/sounds/bruh-sound-effect.mp3', 'loader', '123')"></button>
            </body></html>
        """.trimIndent()
        val extracted = MyInstantsUrlValidator.extractDirectMp3UrlFromHtml(
            "https://www.myinstants.com/en/instant/bruh/",
            html
        )
        assertEquals("https://www.myinstants.com/media/sounds/bruh-sound-effect.mp3", extracted)
    }

    @Test
    fun zipEntryValidator_blocksPathTraversalAttempts() {
        val baseDir = File(System.getProperty("java.io.tmpdir"), "stiksound_zip_test")
        assertNotNull(MediaValidator.validateZipEntryDestination(baseDir, "manifest.json"))
        assertNotNull(MediaValidator.validateZipEntryDestination(baseDir, "image.png"))

        assertNull(MediaValidator.validateZipEntryDestination(baseDir, "../evil.sh"))
        assertNull(MediaValidator.validateZipEntryDestination(baseDir, "sub/../../evil.sh"))
        assertNull(MediaValidator.validateZipEntryDestination(baseDir, "/etc/passwd"))
        assertNull(MediaValidator.validateZipEntryDestination(baseDir, "\\windows\\system32"))
    }

    @Test
    fun mediaValidator_enforcesImageAndAudioLimits() {
        assertTrue(
            MediaValidator.validateImageMetadata(
                sizeBytes = MediaValidationConstants.MAX_IMAGE_SIZE_BYTES + 1,
                width = 512,
                height = 512,
                mimeType = "image/png"
            ) is ValidationResult.Invalid
        )
        assertTrue(
            MediaValidator.validateImageMetadata(
                sizeBytes = 1024,
                width = 8001,
                height = 512,
                mimeType = "image/png"
            ) is ValidationResult.Invalid
        )
        assertTrue(
            MediaValidator.validateAudioMetadata(
                sizeBytes = 1024,
                durationMs = MediaValidationConstants.MAX_AUDIO_DURATION_MS + 1000,
                fileName = "clip.mp3",
                mimeType = "audio/mpeg"
            ) is ValidationResult.Invalid
        )
    }
}
