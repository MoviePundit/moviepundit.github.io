package com.moviepundit.phone

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object TmdbClient {
    private val BASES = listOf(
        "https://moviepundit.netlify.app/api/tmdb",
        "https://api.themoviedb.org/3",
        "https://api.tmdb.org/3"
    )
    private val executor = Executors.newFixedThreadPool(6)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cache = ConcurrentHashMap<String, Pair<Long, String>>()
    @Volatile private var preferredBase: String? = null
    private const val TTL_MS = 10 * 60 * 1000L

    fun clearCache() {
        cache.clear()
        preferredBase = null
    }

    private fun fetchJson(ctx: Context, path: String, query: String = ""): JSONObject {
        val key = Store.getTmdbKey(ctx)
        val sep = if (query.isEmpty()) "" else "&$query"
        val cacheKey = "$key|$path|$sep"

        val cached = cache[cacheKey]
        if (cached != null && System.currentTimeMillis() - cached.first < TTL_MS) {
            return JSONObject(cached.second)
        }

        val candidates = buildList {
            preferredBase?.let { add(it) }
            addAll(BASES)
        }.distinct()

        var lastErr: Exception? = null
        for (base in candidates) {
            val urlStr = "$base$path?api_key=${URLEncoder.encode(key, "UTF-8")}&language=en-US$sep"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 6000
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastErr = RuntimeException("TMDB HTTP $code at $base")
                    continue
                }
                val contentType = conn.contentType ?: ""
                if (!contentType.contains("application/json", ignoreCase = true)) {
                    lastErr = RuntimeException("Non-JSON response at $base")
                    continue
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(body)
                preferredBase = base
                cache[cacheKey] = System.currentTimeMillis() to body
                return json
            } catch (e: Exception) {
                lastErr = e
            } finally {
                conn.disconnect()
            }
        }
        throw (lastErr ?: RuntimeException("Could not reach TMDB"))
    }

    fun fetchListAsync(
        ctx: Context,
        path: String,
        fallbackType: String,
        query: String = "",
        onDone: (List<MediaItem>) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        executor.execute {
            val items = try {
                val json = fetchJson(appCtx, path, query)
                parseMediaArray(json.optJSONArray("results"), fallbackType)
            } catch (_: Exception) {
                emptyList()
            }
            mainHandler.post { onDone(items) }
        }
    }

    fun fetchDiscoverPageAsync(
        ctx: Context,
        mediaType: String,
        query: String,
        page: Int,
        onDone: (List<MediaItem>, Boolean) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        val path = if (mediaType == "tv") "/discover/tv" else "/discover/movie"
        val fullQuery = if (query.isBlank()) "page=$page" else "$query&page=$page"
        executor.execute {
            var items: List<MediaItem> = emptyList()
            var hasMore = false
            try {
                val json = fetchJson(appCtx, path, fullQuery)
                items = parseMediaArray(json.optJSONArray("results"), mediaType)
                val curPage = json.optInt("page", page)
                val totalPages = json.optInt("total_pages", 1).coerceAtMost(20)
                hasMore = curPage < totalPages && items.isNotEmpty()
            } catch (_: Exception) {
            }
            mainHandler.post { onDone(items, hasMore) }
        }
    }

    fun fetchGenresAsync(
        ctx: Context,
        mediaType: String,
        onDone: (List<Pair<String, String>>) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        val path = if (mediaType == "tv") "/genre/tv/list" else "/genre/movie/list"
        executor.execute {
            val list = mutableListOf<Pair<String, String>>()
            try {
                val json = fetchJson(appCtx, path)
                val arr = json.optJSONArray("genres")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optInt("id", 0)
                        val name = o.optString("name", "")
                        if (id > 0 && name.isNotBlank()) list.add(id.toString() to name)
                    }
                }
            } catch (_: Exception) {
            }
            mainHandler.post { onDone(list) }
        }
    }

    fun searchMultiAsync(ctx: Context, q: String, onDone: (List<MediaItem>) -> Unit) {
        val encoded = URLEncoder.encode(q.trim(), "UTF-8")
        fetchListAsync(
            ctx,
            "/search/multi",
            "movie",
            "query=$encoded&include_adult=false"
        ) { list ->
            onDone(list.filter { it.mediaType == "movie" || it.mediaType == "tv" })
        }
    }

    fun fetchDetailsAsync(
        ctx: Context,
        mediaType: String,
        id: Int,
        onDone: (MediaDetails?) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        executor.execute {
            val details = try {
                val json = fetchJson(appCtx, "/$mediaType/$id", "append_to_response=similar")
                val item = parseMediaObject(json, mediaType)
                val genres = mutableListOf<String>()
                json.optJSONArray("genres")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        genres.add(arr.getJSONObject(i).optString("name"))
                    }
                }
                val seasons = mutableListOf<Int>()
                json.optJSONArray("seasons")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val sn = arr.getJSONObject(i).optInt("season_number", 0)
                        if (sn > 0) seasons.add(sn)
                    }
                }
                val similarArr = json.optJSONObject("similar")?.optJSONArray("results")
                MediaDetails(
                    item = item,
                    tagline = json.optString("tagline", ""),
                    runtimeMinutes = json.optInt("runtime", 0),
                    numberOfSeasons = json.optInt("number_of_seasons", seasons.size),
                    genres = genres,
                    seasonNumbers = if (seasons.isNotEmpty()) seasons else listOf(1),
                    similar = parseMediaArray(similarArr, mediaType).take(12)
                )
            } catch (_: Exception) {
                null
            }
            mainHandler.post { onDone(details) }
        }
    }

    fun fetchSeasonAsync(
        ctx: Context,
        tvId: Int,
        seasonNumber: Int,
        onDone: (List<EpisodeItem>) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        executor.execute {
            val episodes = mutableListOf<EpisodeItem>()
            try {
                val json = fetchJson(appCtx, "/tv/$tvId/season/$seasonNumber")
                val arr = json.optJSONArray("episodes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        episodes.add(
                            EpisodeItem(
                                seasonNumber = seasonNumber,
                                episodeNumber = o.optInt("episode_number", i + 1),
                                name = o.optString("name", "Episode ${i + 1}"),
                                overview = o.optString("overview", ""),
                                stillPath = o.optString("still_path", ""),
                                runtime = o.optInt("runtime", 0)
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
            mainHandler.post { onDone(episodes) }
        }
    }

    private fun parseMediaArray(arr: JSONArray?, fallbackType: String): List<MediaItem> {
        if (arr == null) return emptyList()
        val list = mutableListOf<MediaItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mType = o.optString("media_type", fallbackType)
            if (mType == "person") continue
            list.add(parseMediaObject(o, mType))
        }
        return list
    }

    private fun parseMediaObject(o: JSONObject, fallbackType: String): MediaItem {
        val mType = when {
            o.optString("media_type") == "tv" -> "tv"
            o.optString("media_type") == "movie" -> "movie"
            o.has("first_air_date") && !o.has("release_date") -> "tv"
            else -> fallbackType
        }
        val title = o.optString("title").ifBlank { o.optString("name", "Untitled") }
        val date = o.optString("release_date").ifBlank { o.optString("first_air_date", "") }
        return MediaItem(
            id = o.optInt("id"),
            mediaType = mType,
            title = title,
            overview = o.optString("overview", ""),
            posterPath = o.optString("poster_path", ""),
            backdropPath = o.optString("backdrop_path", ""),
            releaseDate = date,
            voteAverage = o.optDouble("vote_average", 0.0),
            voteCount = o.optInt("vote_count", 0),
            popularity = o.optDouble("popularity", 0.0)
        )
    }
}
