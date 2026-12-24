package com.moviepundit.tv

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Classifies WebView network requests to sniff playable HLS/DASH/progressive streams
 * and side-loaded subtitles for handoff to native Media3 / ExoPlayer.
 * Inspired by m-salehi-v/mrowser's browse -> sniff -> handoff -> play pipeline.
 */
object StreamSniffer {

    enum class StreamKind(val mimeType: String, val priority: Int) {
        HLS("application/x-mpegURL", 3),
        DASH("application/dash+xml", 2),
        FILE("video/mp4", 1)
    }

    data class StreamCandidate(
        val url: String,
        val kind: StreamKind,
        val score: Int,
        val isMaster: Boolean,
        val referer: String,
        val origin: String,
        val userAgent: String,
        val cookie: String
    )

    data class SubtitleTrack(
        val url: String,
        val mimeType: String,
        val label: String
    )

    private val IGNORE_HINTS = listOf(
        "doubleclick", "googlesyndication", "exoclick", "popads", "propeller",
        "adsterra", "banner", "preroll", "midroll", "vast", "vpaid",
        "preview", "trailer", "sprite", "thumb", "poster", "favicon",
        "/seg-", "/segment", "chunk-", "init.mp4"
    )

    private val HLS_EXTENSIONS = listOf(".m3u8", ".m3u")
    private val DASH_EXTENSIONS = listOf(".mpd")
    private val FILE_EXTENSIONS = listOf(".mp4", ".m4v", ".webm", ".mkv")
    private val SUB_EXTENSIONS = listOf(".vtt", ".srt")

    fun classifyStream(urlStr: String): StreamKind? {
        val lower = urlStr.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (IGNORE_HINTS.any { lower.contains(it) }) return null

        val path = try {
            Uri.parse(urlStr).path?.lowercase(Locale.US).orEmpty()
        } catch (_: Exception) {
            lower.substringBefore("?")
        }

        return when {
            HLS_EXTENSIONS.any { path.endsWith(it) } || lower.contains(".m3u8?") -> StreamKind.HLS
            DASH_EXTENSIONS.any { path.endsWith(it) } || lower.contains(".mpd?") -> StreamKind.DASH
            FILE_EXTENSIONS.any { path.endsWith(it) } -> {
                // Skip tiny numbered HLS/DASH fMP4 segments (e.g., seg_001.mp4, 12.mp4)
                val file = path.substringAfterLast('/')
                if (file.matches(Regex("^\\d+\\.(mp4|m4v)$"))) null else StreamKind.FILE
            }
            else -> null
        }
    }

    /**
     * Ranks candidates so adaptive master playlists (containing 360p-1080p/4K) and high-res
     * streams always beat low-quality single-variant playlists that players fetch first.
     */
    private fun scoreStream(urlStr: String, kind: StreamKind): Pair<Int, Boolean> {
        val lower = urlStr.lowercase(Locale.US)
        var score = kind.priority * 100

        val isMaster = lower.contains("master") ||
            lower.contains("playlist") ||
            lower.contains("manifest") ||
            lower.contains("multi")
        if (isMaster) score += 60

        // Penalize single-variant sub-playlists (often loaded first for fast startup)
        val isSubVariant = lower.contains("chunklist") ||
            lower.contains("index-v") ||
            lower.contains("level_") ||
            lower.contains("variant")
        if (isSubVariant) score -= 20

        // Explicit resolution hints in URL/path
        when {
            lower.contains("2160") || lower.contains("4k") || lower.contains("uhd") -> score += 45
            lower.contains("1080") || lower.contains("fhd") -> score += 35
            lower.contains("720") || Regex("(^|[^a-z])hd([^a-z]|$)").containsMatchIn(lower) -> score += 20
            lower.contains("480") || lower.contains("540") -> score += 5
            lower.contains("360") || lower.contains("240") || lower.contains("144") || lower.contains("/low") -> score -= 30
        }

        return score to isMaster
    }

    fun classifySubtitle(urlStr: String): SubtitleTrack? {
        val lower = urlStr.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val path = try {
            Uri.parse(urlStr).path?.lowercase(Locale.US).orEmpty()
        } catch (_: Exception) {
            lower.substringBefore("?")
        }
        val mime = when {
            path.endsWith(".vtt") || lower.contains(".vtt?") -> "text/vtt"
            path.endsWith(".srt") || lower.contains(".srt?") -> "application/x-subrip"
            else -> return null
        }
        val label = inferSubtitleLabel(path)
        return SubtitleTrack(url = urlStr, mimeType = mime, label = label)
    }

    private fun inferSubtitleLabel(path: String): String {
        val name = path.substringAfterLast('/').substringBefore('?')
        return when {
            name.contains("eng") || name.contains("_en") || name.contains("-en") -> "English"
            name.contains("hin") || name.contains("_hi") -> "Hindi"
            name.contains("spa") || name.contains("_es") -> "Spanish"
            name.contains("fra") || name.contains("_fr") -> "French"
            name.contains("deu") || name.contains("_de") -> "German"
            name.contains("ara") || name.contains("_ar") -> "Arabic"
            name.contains("por") || name.contains("_pt") -> "Portuguese"
            else -> "Subtitle"
        }
    }

    /**
     * Thread-safe collector scoped to one page load in PlayerActivity.
     */
    class Session {
        @Volatile var bestCandidate: StreamCandidate? = null
            private set
        val subtitles = CopyOnWriteArrayList<SubtitleTrack>()
        @Volatile var handedOff = false

        fun reset() {
            bestCandidate = null
            subtitles.clear()
            handedOff = false
        }

        fun inspect(
            request: WebResourceRequest,
            fallbackReferer: String,
            defaultUserAgent: String
        ): StreamCandidate? {
            val url = request.url?.toString() ?: return null

            classifySubtitle(url)?.let { sub ->
                if (subtitles.none { it.url == sub.url }) {
                    subtitles.add(sub)
                }
                return null
            }

            val kind = classifyStream(url) ?: return null
            val (score, isMaster) = scoreStream(url, kind)
            val current = bestCandidate
            if (current != null && score <= current.score) {
                return null
            }

            val headers = request.requestHeaders ?: emptyMap()
            val referer = headers["Referer"] ?: headers["referer"] ?: fallbackReferer
            val origin = headers["Origin"] ?: headers["origin"] ?: deriveOrigin(referer)
            val ua = headers["User-Agent"] ?: headers["user-agent"] ?: defaultUserAgent
            val cookie = try {
                CookieManager.getInstance().getCookie(url).orEmpty()
            } catch (_: Exception) {
                ""
            }

            val candidate = StreamCandidate(
                url = url,
                kind = kind,
                score = score,
                isMaster = isMaster,
                referer = referer,
                origin = origin,
                userAgent = ua,
                cookie = cookie
            )
            bestCandidate = candidate
            return candidate
        }

        private fun deriveOrigin(referer: String): String {
            return try {
                val u = Uri.parse(referer)
                if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                    "${u.scheme}://${u.host}"
                } else ""
            } catch (_: Exception) {
                ""
            }
        }
    }
}
