package com.example.domain.validation

import java.net.URI
import java.util.Locale

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String, val isDirectMp3: Boolean) : UrlValidationResult()
    data class Invalid(val reason: String) : UrlValidationResult()
}

/**
 * Strict security validator for public MyInstants URLs.
 * Enforces HTTPS-only, allowlisted exact MyInstants hosts, rejects credentials/custom ports/IPs,
 * and validates any extracted MP3 stream URLs and redirect targets against the same allowlist.
 */
object MyInstantsUrlValidator {

    private val ALLOWED_HOSTS: Set<String> = setOf(
        "myinstants.com",
        "www.myinstants.com"
    )

    private val SOUND_PATH_REGEX = Regex(
        """(?i)(https?://(?:www\.)?myinstants\.com)?(/media/sounds/[A-Za-z0-9._~%\-+/()]+\.mp3(?:\?[^"'<>\\\s]*)?)"""
    )

    private val ONCLICK_PLAY_REGEX = Regex(
        """(?i)play\s*\(\s*['"]([^'"]+\.mp3(?:\?[^'"]*)?)['"]"""
    )

    private val AUDIO_SRC_REGEX = Regex(
        """(?i)(?:href|src|data-url)\s*=\s*['"]([^'"]+\.mp3(?:\?[^'"]*)?)['"]"""
    )

    fun validateUserInputUrl(rawInput: String): UrlValidationResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Please paste a MyInstants HTTPS URL.")
        }
        if (trimmed.length > 2048) {
            return UrlValidationResult.Invalid("URL is too long.")
        }
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) {
            return UrlValidationResult.Invalid("URL contains invalid characters or spaces.")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Invalid URL format.")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https") {
            return UrlValidationResult.Invalid("Only HTTPS links from myinstants.com are allowed.")
        }

        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return UrlValidationResult.Invalid("URLs containing credentials are not permitted.")
        }

        if (uri.port != -1 && uri.port != 443) {
            return UrlValidationResult.Invalid("Non-standard ports are not allowed.")
        }

        val host = uri.host?.lowercase(Locale.ROOT)
            ?: return UrlValidationResult.Invalid("URL is missing a valid host.")

        if (host !in ALLOWED_HOSTS) {
            return UrlValidationResult.Invalid(
                "Only myinstants.com and www.myinstants.com links are supported."
            )
        }

        val path = uri.rawPath.orEmpty()
        if (path.contains("..")) {
            return UrlValidationResult.Invalid("URL path contains invalid traversal segments.")
        }

        val isDirectMp3 = path.lowercase(Locale.ROOT).endsWith(".mp3")
        return UrlValidationResult.Valid(
            normalizedUrl = uri.normalize().toASCIIString(),
            isDirectMp3 = isDirectMp3
        )
    }

    /**
     * Resolves and validates a relative or absolute redirect / MP3 asset URL against the
     * strict HTTPS + MyInstants host allowlist.
     */
    fun resolveAndValidateTarget(baseUrl: String, candidate: String): UrlValidationResult {
        val cleaned = candidate.trim()
            .replace("\\/", "/")
            .replace("&amp;", "&")
        if (cleaned.isEmpty()) {
            return UrlValidationResult.Invalid("Empty audio stream URL.")
        }

        val resolved = try {
            val baseUri = URI(baseUrl)
            if (cleaned.startsWith("http://", ignoreCase = true)) {
                // Upgrade MyInstants http links only if host is strictly allowed after parse
                val candidateUri = URI(cleaned)
                val host = candidateUri.host?.lowercase(Locale.ROOT)
                if (host in ALLOWED_HOSTS) {
                    URI(
                        "https",
                        null,
                        host,
                        -1,
                        candidateUri.path,
                        candidateUri.query,
                        null
                    ).toASCIIString()
                } else {
                    return UrlValidationResult.Invalid("Blocked non-HTTPS or untrusted host.")
                }
            } else {
                baseUri.resolve(cleaned).toASCIIString()
            }
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Malformed audio stream URL.")
        }

        return validateUserInputUrl(resolved)
    }

    /**
     * Extracts the direct `.mp3` stream URL from a MyInstants HTML page.
     * Prioritizes the primary instant play button or `/media/sounds/<sound>.mp3` stream paths.
     */
    fun extractDirectMp3UrlFromHtml(pageUrl: String, html: String): String? {
        // 1. Prefer explicit play('/media/sounds/...') handlers on instant pages
        val playMatches = ONCLICK_PLAY_REGEX.findAll(html).map { it.groupValues[1] }.toList()
        for (match in playMatches) {
            val validated = resolveAndValidateTarget(pageUrl, match)
            if (validated is UrlValidationResult.Valid && validated.isDirectMp3) {
                return validated.normalizedUrl
            }
        }

        // 2. Check explicit /media/sounds/*.mp3 paths
        val soundPathMatches = SOUND_PATH_REGEX.findAll(html).map { it.groupValues[2] }.toList()
        for (match in soundPathMatches) {
            val validated = resolveAndValidateTarget(pageUrl, match)
            if (validated is UrlValidationResult.Valid && validated.isDirectMp3) {
                return validated.normalizedUrl
            }
        }

        // 3. Fallback to href/src/data-url attributes pointing to .mp3 on myinstants.com
        val attrMatches = AUDIO_SRC_REGEX.findAll(html).map { it.groupValues[1] }.toList()
        for (match in attrMatches) {
            val validated = resolveAndValidateTarget(pageUrl, match)
            if (validated is UrlValidationResult.Valid && validated.isDirectMp3) {
                return validated.normalizedUrl
            }
        }

        return null
    }
}
