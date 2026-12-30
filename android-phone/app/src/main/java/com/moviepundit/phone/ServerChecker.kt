package com.moviepundit.phone

import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight parallel reachability & error-page probe for streaming embed servers.
 * Gives instant per-server availability badges on the mobile Detail screen before playback.
 */
object ServerChecker {

    enum class Status {
        CHECKING,
        AVAILABLE,
        CHALLENGE,
        UNAVAILABLE
    }

    data class Result(
        val providerIndex: Int,
        val status: Status,
        val detail: String,
        val latencyMs: Long = 0L
    )

    private const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
    private const val MAX_BODY_CHARS = 32_768

    private val DEAD_HINTS = listOf(
        "media not found", "movie not found", "show not found", "episode not found",
        "video not found", "file not found", "source not found", "no sources found",
        "no stream", "no streams", "video unavailable", "stream unavailable",
        "content unavailable", "has been removed", "404 not found", "page not found",
        "this video cannot be played"
    )

    private val CHALLENGE_HINTS = listOf(
        "cf-challenge", "just a moment", "checking your browser", "attention required",
        "turnstile", "enable javascript and cookies"
    )

    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)

    fun cancelPending() {
        generation.incrementAndGet()
    }

    fun checkAll(
        providers: List<StreamProvider>,
        mediaType: String,
        tmdbId: Int,
        season: Int,
        episode: Int,
        onResult: (Result) -> Unit
    ) {
        val myGen = generation.incrementAndGet()
        providers.forEachIndexed { idx, provider ->
            val urlStr = provider.buildUrl(mediaType, tmdbId, season, episode, 0)
            executor.execute {
                if (generation.get() != myGen) return@execute
                val res = probeOne(idx, urlStr)
                if (generation.get() != myGen) return@execute
                mainHandler.post {
                    if (generation.get() == myGen) {
                        onResult(res)
                    }
                }
            }
        }
    }

    private fun probeOne(index: Int, urlStr: String): Result {
        val t0 = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 3500
                readTimeout = 4500
                requestMethod = "GET"
                setRequestProperty("User-Agent", DESKTOP_UA)
                setRequestProperty("Referer", "https://moviepundit.github.io/")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            }
            val code = conn.responseCode
            val latency = (System.currentTimeMillis() - t0).coerceAtLeast(1L)

            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val snippet = try {
                if (stream != null) {
                    BufferedReader(InputStreamReader(stream)).use { reader ->
                        val buf = CharArray(MAX_BODY_CHARS)
                        val read = reader.read(buf, 0, buf.size)
                        if (read > 0) String(buf, 0, read) else ""
                    }
                } else ""
            } catch (_: Exception) {
                ""
            }
            val lower = snippet.lowercase(Locale.US)

            when {
                CHALLENGE_HINTS.any { lower.contains(it) } ->
                    Result(index, Status.CHALLENGE, "Check", latency)
                code == 403 || code == 429 || code == 503 ->
                    Result(index, Status.CHALLENGE, "HTTP $code", latency)
                code in 200..299 -> {
                    val dead = DEAD_HINTS.firstOrNull { lower.contains(it) }
                    if (dead != null) {
                        Result(index, Status.UNAVAILABLE, "Not found", latency)
                    } else if (snippet.isBlank()) {
                        Result(index, Status.UNAVAILABLE, "Empty", latency)
                    } else {
                        Result(index, Status.AVAILABLE, "${latency}ms", latency)
                    }
                }
                else -> Result(index, Status.UNAVAILABLE, "HTTP $code", latency)
            }
        } catch (e: java.net.SocketTimeoutException) {
            Result(index, Status.UNAVAILABLE, "Timeout", System.currentTimeMillis() - t0)
        } catch (_: Exception) {
            Result(index, Status.UNAVAILABLE, "Offline", System.currentTimeMillis() - t0)
        } finally {
            conn?.disconnect()
        }
    }
}
