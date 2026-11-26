package com.example.data.network

import android.content.Context
import com.example.data.media.AudioWaveformExtractor
import com.example.domain.model.AudioAsset
import com.example.domain.model.MediaValidationConstants
import com.example.domain.validation.MyInstantsUrlValidator
import com.example.domain.validation.UrlValidationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Secure MyInstants fetcher backed by OkHttp.
 * Enforces HTTPS-only on myinstants.com / www.myinstants.com, 20-second timeout,
 * verified redirect hops only, 2 MB HTML cap, and 25 MB audio download cap.
 */
class MyInstantsRepository(
    private val context: Context,
    private val audioWaveformExtractor: AudioWaveformExtractor
) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(MediaValidationConstants.MYINSTANTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(MediaValidationConstants.MYINSTANTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(MediaValidationConstants.MYINSTANTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(MediaValidationConstants.MYINSTANTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val workspaceDir: File
        get() = File(context.cacheDir, "workspace_media").apply { mkdirs() }

    suspend fun fetchSoundFromUrl(rawUrl: String): Result<AudioAsset> = withContext(Dispatchers.IO) {
        try {
            val validation = MyInstantsUrlValidator.validateUserInputUrl(rawUrl)
            if (validation is UrlValidationResult.Invalid) {
                return@withContext Result.failure(IllegalArgumentException(validation.reason))
            }
            val validInput = validation as UrlValidationResult.Valid

            val mp3Url: String = if (validInput.isDirectMp3) {
                validInput.normalizedUrl
            } else {
                val (finalPageUrl, html) = fetchValidatedText(
                    startUrl = validInput.normalizedUrl,
                    maxBytes = MediaValidationConstants.MYINSTANTS_MAX_HTML_BYTES
                )
                MyInstantsUrlValidator.extractDirectMp3UrlFromHtml(finalPageUrl, html)
                    ?: throw IOException(
                        "Could not find a playable MP3 sound on that MyInstants page. " +
                            "Make sure you pasted a specific sound button URL."
                    )
            }

            val displayName = extractNiceNameFromUrl(mp3Url)
            val destFile = File(workspaceDir, "myinstants_${System.currentTimeMillis()}.mp3")
            val downloadedBytes = downloadValidatedAudioToFile(
                startUrl = mp3Url,
                destFile = destFile,
                maxBytes = MediaValidationConstants.MAX_AUDIO_SIZE_BYTES
            )

            val asset = audioWaveformExtractor.inspectLocalAudioFile(
                file = destFile,
                displayName = displayName,
                mimeTypeHint = "audio/mpeg",
                sizeBytes = downloadedBytes,
                sourceLabel = "MyInstants"
            )
            Result.success(asset)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchValidatedText(startUrl: String, maxBytes: Long): Pair<String, String> {
        val (finalUrl, response) = executeWithValidatedRedirects(startUrl)
        response.use { res ->
            if (!res.isSuccessful) {
                throw IOException("MyInstants returned HTTP ${res.code}.")
            }
            val body = res.body ?: throw IOException("Empty response from MyInstants.")
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IOException("MyInstants page exceeded safe size limit.")
            }

            val output = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("MyInstants page exceeded safe size limit.")
                    }
                    output.write(buf, 0, read)
                }
            }
            return finalUrl to output.toString(Charsets.UTF_8.name())
        }
    }

    private fun downloadValidatedAudioToFile(
        startUrl: String,
        destFile: File,
        maxBytes: Long
    ): Long {
        val (_, response) = executeWithValidatedRedirects(startUrl)
        response.use { res ->
            if (!res.isSuccessful) {
                throw IOException("Failed to download audio stream (HTTP ${res.code}).")
            }
            val body = res.body ?: throw IOException("Empty audio response from MyInstants.")
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IllegalArgumentException("Audio exceeds the 25 MB maximum size limit.")
            }

            var totalBytes = 0L
            try {
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > maxBytes) {
                                throw IllegalArgumentException(
                                    "Audio exceeds the 25 MB maximum size limit."
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            } catch (e: Exception) {
                destFile.delete()
                throw e
            }
            return totalBytes
        }
    }

    /**
     * Executes an HTTP GET request while manually validating every redirect hop (up to 3)
     * against the strict HTTPS + MyInstants host allowlist.
     */
    private fun executeWithValidatedRedirects(startUrl: String): Pair<String, Response> {
        var currentUrl = startUrl
        var redirects = 0
        val maxRedirects = 3

        while (true) {
            val request = Request.Builder()
                .url(currentUrl)
                .header(
                    "User-Agent",
                    "StikSoundAndroid/1.0 (+https://github.com/SilverFeit/StikSound)"
                )
                .header("Accept", "*/*")
                .get()
                .build()

            val response = client.newCall(request).execute()
            if (response.code in setOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect response missing Location header.")
                }
                if (redirects >= maxRedirects) {
                    throw IOException("Too many redirects while contacting MyInstants.")
                }
                val validatedNext = MyInstantsUrlValidator.resolveAndValidateTarget(currentUrl, location)
                if (validatedNext is UrlValidationResult.Invalid) {
                    throw SecurityException("Blocked unsafe redirect: ${validatedNext.reason}")
                }
                currentUrl = (validatedNext as UrlValidationResult.Valid).normalizedUrl
                redirects++
            } else {
                return currentUrl to response
            }
        }
    }

    private fun extractNiceNameFromUrl(mp3Url: String): String {
        return try {
            val rawSegment = URI(mp3Url).rawPath.substringAfterLast('/')
            val decoded = URLDecoder.decode(rawSegment, "UTF-8")
            if (decoded.isNotBlank()) decoded else "myinstants_sound.mp3"
        } catch (_: Exception) {
            "myinstants_sound.mp3"
        }
    }
}
