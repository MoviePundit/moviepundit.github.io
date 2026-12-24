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

    data class QualityOption(
        val label: String,
        val height: Int,
        val url: String,
        val mimeType: String,
        val referer: String = "",
        val origin: String = "",
        val cookie: String = ""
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
    private val HLS_QUERY_REGEX = Regex("\\.m3u8(\\?|&|#|$)")
    private val DASH_QUERY_REGEX = Regex("\\.mpd(\\?|&|#|$)")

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
            HLS_EXTENSIONS.any { path.endsWith(it) } || HLS_QUERY_REGEX.containsMatchIn(lower) -> StreamKind.HLS
            DASH_EXTENSIONS.any { path.endsWith(it) } || DASH_QUERY_REGEX.containsMatchIn(lower) -> StreamKind.DASH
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
        val qualityOptions = CopyOnWriteArrayList<QualityOption>()
        @Volatile var handedOff = false

        fun reset() {
            bestCandidate = null
            subtitles.clear()
            qualityOptions.clear()
            handedOff = false
        }

        fun preferredQuality(): QualityOption? {
            if (qualityOptions.isEmpty()) return null
            val sorted = qualityOptions.sortedByDescending { it.height }
            // Prefer 1080p on TV sticks for sharpness + memory safety; else highest <= 1080p; else highest available
            return sorted.firstOrNull { it.height == 1080 }
                ?: sorted.firstOrNull { it.height in 1..1080 }
                ?: sorted.first()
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

        /**
         * Parses multi-quality JSON responses intercepted from in-page fetch/XHR calls
         * (e.g. VidLink's /api/b/movie/... returning stream.qualities = {"360": ..., "720": ..., "1080": ...}).
         */
        fun recordJsonQualities(
            jsonText: String,
            fallbackReferer: String,
            defaultUserAgent: String
        ): StreamCandidate? {
            if (jsonText.isBlank()) return null
            return try {
                val root = org.json.JSONObject(jsonText)
                val streamObj = root.optJSONObject("stream") ?: root
                val added = mutableListOf<QualityOption>()

                // 1) Captions / subtitles bundled in JSON
                val captions = streamObj.optJSONArray("captions") ?: root.optJSONArray("captions")
                if (captions != null) {
                    for (i in 0 until captions.length()) {
                        val c = captions.optJSONObject(i) ?: continue
                        val cUrl = c.optString("url").takeIf { it.startsWith("http") } ?: continue
                        val cLabel = c.optString("language").ifBlank { c.optString("label").ifBlank { "Subtitle" } }
                        val cMime = if (cUrl.lowercase(Locale.US).contains(".vtt")) "text/vtt" else "application/x-subrip"
                        if (subtitles.none { it.url == cUrl }) {
                            subtitles.add(SubtitleTrack(url = cUrl, mimeType = cMime, label = cLabel))
                        }
                    }
                }

                // 2) Adaptive HLS/DASH playlist URL if provided directly in JSON
                val playlistUrl = streamObj.optString("playlist").trim()
                if (playlistUrl.startsWith("http")) {
                    val kind = classifyStream(playlistUrl) ?: StreamKind.HLS
                    val origin = deriveOrigin(fallbackReferer)
                    val cookie = try {
                        CookieManager.getInstance().getCookie(playlistUrl).orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    val candidate = StreamCandidate(
                        url = playlistUrl,
                        kind = kind,
                        score = kind.priority * 100 + 60,
                        isMaster = true,
                        referer = fallbackReferer,
                        origin = origin,
                        userAgent = defaultUserAgent,
                        cookie = cookie
                    )
                    val current = bestCandidate
                    if (current == null || candidate.score > current.score) {
                        bestCandidate = candidate
                        return candidate
                    }
                }

                // 3) VidLink-style qualities map: { "360": { "type": "mp4", "url": "..." }, "1080": { ... } }
                val qualitiesObj = streamObj.optJSONObject("qualities")
                if (qualitiesObj != null) {
                    val keys = qualitiesObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val q = qualitiesObj.optJSONObject(key) ?: continue
                        val qUrl = q.optString("url").trim()
                        if (!qUrl.startsWith("http")) continue
                        val height = key.filter { it.isDigit() }.toIntOrNull() ?: 0
                        val label = if (height > 0) "${height}p" else key
                        val type = q.optString("type").lowercase(Locale.US)
                        val mime = when {
                            type.contains("hls") || type.contains("m3u8") || HLS_QUERY_REGEX.containsMatchIn(qUrl.lowercase(Locale.US)) ->
                                StreamKind.HLS.mimeType
                            type.contains("dash") || DASH_QUERY_REGEX.containsMatchIn(qUrl.lowercase(Locale.US)) ->
                                StreamKind.DASH.mimeType
                            else -> StreamKind.FILE.mimeType
                        }
                        val hObj = q.optJSONObject("headers")
                        val ref = hObj?.optString("Referer")?.ifBlank { hObj.optString("referer") }
                            ?.ifBlank { fallbackReferer } ?: fallbackReferer
                        val ori = hObj?.optString("Origin")?.ifBlank { hObj.optString("origin") }
                            ?.ifBlank { deriveOrigin(ref) } ?: deriveOrigin(ref)
                        val cookie = try {
                            CookieManager.getInstance().getCookie(qUrl).orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        added.add(QualityOption(label, height, qUrl, mime, ref, ori, cookie))
                    }
                }

                // 4) Generic sources array: [{ "file"/"url": "...", "label"/"quality": "1080p", "type": "mp4" }]
                val sourcesArr = streamObj.optJSONArray("sources") ?: root.optJSONArray("sources")
                if (sourcesArr != null) {
                    for (i in 0 until sourcesArr.length()) {
                        val s = sourcesArr.optJSONObject(i) ?: continue
                        val sUrl = s.optString("file").ifBlank { s.optString("url") }.ifBlank { s.optString("src") }.trim()
                        if (!sUrl.startsWith("http")) continue
                        val rawLabel = s.optString("label").ifBlank { s.optString("quality") }.ifBlank { s.optString("res") }
                        val height = Regex("(\\d{3,4})").find(rawLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val label = when {
                            height > 0 -> "${height}p"
                            rawLabel.isNotBlank() -> rawLabel
                            else -> "Quality ${i + 1}"
                        }
                        val type = s.optString("type").lowercase(Locale.US)
                        val mime = when {
                            type.contains("hls") || type.contains("mpegurl") || HLS_QUERY_REGEX.containsMatchIn(sUrl.lowercase(Locale.US)) ->
                                StreamKind.HLS.mimeType
                            type.contains("dash") || DASH_QUERY_REGEX.containsMatchIn(sUrl.lowercase(Locale.US)) ->
                                StreamKind.DASH.mimeType
                            else -> StreamKind.FILE.mimeType
                        }
                        val cookie = try {
                            CookieManager.getInstance().getCookie(sUrl).orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        added.add(QualityOption(label, height, sUrl, mime, fallbackReferer, deriveOrigin(fallbackReferer), cookie))
                    }
                }

                if (added.isEmpty()) return null

                added.forEach { opt ->
                    if (qualityOptions.none { it.label == opt.label && it.url == opt.url }) {
                        qualityOptions.add(opt)
                    }
                }

                val bestOpt = preferredQuality() ?: return null
                val kind = when (bestOpt.mimeType) {
                    StreamKind.HLS.mimeType -> StreamKind.HLS
                    StreamKind.DASH.mimeType -> StreamKind.DASH
                    else -> StreamKind.FILE
                }
                val isMultiQuality = qualityOptions.size > 1
                // Score above a lone sniffed progressive MP4 so JSON-resolved best quality always wins
                val score = kind.priority * 100 + (if (isMultiQuality) 55 else 0) + (bestOpt.height / 50)
                val current = bestCandidate
                if (current == null || score > current.score) {
                    val candidate = StreamCandidate(
                        url = bestOpt.url,
                        kind = kind,
                        score = score,
                        isMaster = isMultiQuality,
                        referer = bestOpt.referer.ifBlank { fallbackReferer },
                        origin = bestOpt.origin.ifBlank { deriveOrigin(fallbackReferer) },
                        userAgent = defaultUserAgent,
                        cookie = bestOpt.cookie
                    )
                    bestCandidate = candidate
                    candidate
                } else null
            } catch (_: Exception) {
                null
            }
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
