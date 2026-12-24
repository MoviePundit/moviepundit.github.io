package com.moviepundit.tv

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object Store {
    private const val PREF_NAME = "moviepundit_tv_prefs"
    private const val KEY_TMDB = "tmdb_api_key"
    private const val KEY_DEFAULT_PROVIDER = "default_provider"
    private const val KEY_ADBLOCK_MODE = "adblock_mode"
    private const val KEY_AUTO_NATIVE_PLAYER = "auto_native_player"
    private const val KEY_PROVIDER_OVERRIDES = "provider_overrides"
    private const val KEY_WATCHLIST = "watchlist"
    private const val KEY_HISTORY = "history"

    const val DEFAULT_TMDB_KEY = "6bfb8e2d2933cc9cc5586ad5d076f34d"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun defaultProviders(): List<StreamProvider> = listOf(
        StreamProvider(
            id = "vidlink",
            name = "VidLink",
            tag = "HD",
            defaultBaseUrl = "https://vidlink.pro",
            movieTemplate = "{base}/movie/{id}?primaryColor=e50914&secondaryColor=1a1a22&iconColor=f4f4f6&icons=vid&title=true&poster=true&autoplay=true",
            tvTemplate = "{base}/tv/{id}/{season}/{episode}?primaryColor=e50914&secondaryColor=1a1a22&iconColor=f4f4f6&icons=vid&title=true&poster=true&autoplay=true&nextbutton=true"
        ),
        StreamProvider(
            id = "vidsrc_sh",
            name = "VidSrc SH",
            tag = "HD",
            defaultBaseUrl = "https://vidsrc.sh",
            movieTemplate = "{base}/embed/movie?tmdb={id}",
            tvTemplate = "{base}/embed/tv?tmdb={id}&season={season}&episode={episode}"
        ),
        StreamProvider(
            id = "vidsrc_to",
            name = "VidSrc TO",
            tag = "HD",
            defaultBaseUrl = "https://vidsrc.to",
            movieTemplate = "{base}/embed/movie/{id}",
            tvTemplate = "{base}/embed/tv/{id}/{season}/{episode}"
        ),
        StreamProvider(
            id = "autoembed",
            name = "AutoEmbed",
            tag = "Auto",
            defaultBaseUrl = "https://autoembed.me",
            movieTemplate = "{base}/movie/tmdb/{id}",
            tvTemplate = "{base}/tv/tmdb/{id}-{season}-{episode}"
        ),
        StreamProvider(
            id = "vidfast",
            name = "VidFast",
            tag = "Fast",
            defaultBaseUrl = "https://vidfast.vc",
            movieTemplate = "{base}/movie/{id}",
            tvTemplate = "{base}/tv/{id}/{season}/{episode}"
        ),
        StreamProvider(
            id = "2embed",
            name = "2Embed",
            tag = "Alt",
            defaultBaseUrl = "https://www.2embed.cc",
            movieTemplate = "{base}/embed/{id}",
            tvTemplate = "{base}/embedtv/{id}&s={season}&e={episode}"
        ),
        StreamProvider(
            id = "vidsrc_cc",
            name = "VidSrc CC",
            tag = "v2",
            defaultBaseUrl = "https://vidsrc.cc",
            movieTemplate = "{base}/v2/embed/movie/{id}?autoPlay=true",
            tvTemplate = "{base}/v2/embed/tv/{id}/{season}/{episode}?autoPlay=true"
        ),
        StreamProvider(
            id = "multiembed",
            name = "MultiEmbed",
            tag = "Backup",
            defaultBaseUrl = "https://multiembed.mov",
            movieTemplate = "{base}/?video_id={id}&tmdb=1",
            tvTemplate = "{base}/?video_id={id}&tmdb=1&s={season}&e={episode}"
        )
    )

    fun getProviders(ctx: Context): List<StreamProvider> {
        val raw = prefs(ctx).getString(KEY_PROVIDER_OVERRIDES, null)
        val overrides = try {
            if (!raw.isNullOrEmpty()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        return defaultProviders().map { p ->
            val ov = overrides.optJSONObject(p.id)
            if (ov != null) {
                p.baseUrl = ov.optString("baseUrl", p.defaultBaseUrl).ifBlank { p.defaultBaseUrl }
                p.enabled = ov.optBoolean("enabled", true)
            }
            p
        }
    }

    fun getEnabledProviders(ctx: Context): List<StreamProvider> {
        val enabled = getProviders(ctx).filter { it.enabled }
        return if (enabled.isNotEmpty()) enabled else defaultProviders()
    }

    fun saveProviderBaseUrl(ctx: Context, providerId: String, newBaseUrl: String) {
        val raw = prefs(ctx).getString(KEY_PROVIDER_OVERRIDES, null)
        val overrides = try {
            if (!raw.isNullOrEmpty()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        val ov = overrides.optJSONObject(providerId) ?: JSONObject()
        ov.put("baseUrl", newBaseUrl.trim().trimEnd('/'))
        overrides.put(providerId, ov)
        prefs(ctx).edit().putString(KEY_PROVIDER_OVERRIDES, overrides.toString()).apply()
    }

    fun getDefaultProviderId(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_DEFAULT_PROVIDER, "vidlink") ?: "vidlink"
        val enabled = getEnabledProviders(ctx)
        return if (enabled.any { it.id == saved }) saved else enabled.first().id
    }

    fun setDefaultProviderId(ctx: Context, id: String) {
        prefs(ctx).edit().putString(KEY_DEFAULT_PROVIDER, id).apply()
    }

    fun getTmdbKey(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_TMDB, "")?.trim().orEmpty()
        return saved.ifEmpty { DEFAULT_TMDB_KEY }
    }

    fun getCustomTmdbKey(ctx: Context): String =
        prefs(ctx).getString(KEY_TMDB, "")?.trim().orEmpty()

    fun setCustomTmdbKey(ctx: Context, key: String) {
        prefs(ctx).edit().putString(KEY_TMDB, key.trim()).apply()
        TmdbClient.clearCache()
    }

    fun getAdBlockMode(ctx: Context): AdBlockMode {
        val raw = prefs(ctx).getString(KEY_ADBLOCK_MODE, AdBlockMode.STRICT.name)
        return try {
            AdBlockMode.valueOf(raw ?: AdBlockMode.STRICT.name)
        } catch (_: Exception) {
            AdBlockMode.STRICT
        }
    }

    fun setAdBlockMode(ctx: Context, mode: AdBlockMode) {
        prefs(ctx).edit().putString(KEY_ADBLOCK_MODE, mode.name).apply()
    }

    fun isAutoNativePlayerEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_AUTO_NATIVE_PLAYER, true)

    fun setAutoNativePlayerEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_NATIVE_PLAYER, enabled).apply()
    }

    fun resetSettings(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_TMDB)
            .remove(KEY_DEFAULT_PROVIDER)
            .remove(KEY_ADBLOCK_MODE)
            .remove(KEY_AUTO_NATIVE_PLAYER)
            .remove(KEY_PROVIDER_OVERRIDES)
            .apply()
        TmdbClient.clearCache()
    }

    // Watchlist
    fun getWatchlist(ctx: Context): List<MediaItem> =
        readMediaList(prefs(ctx).getString(KEY_WATCHLIST, null))

    fun isInWatchlist(ctx: Context, id: Int, mediaType: String): Boolean =
        getWatchlist(ctx).any { it.id == id && it.mediaType == mediaType }

    fun toggleWatchlist(ctx: Context, item: MediaItem): Boolean {
        val list = getWatchlist(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == item.id && it.mediaType == item.mediaType }
        val saved = if (idx >= 0) {
            list.removeAt(idx)
            false
        } else {
            list.add(0, item)
            true
        }
        writeMediaList(ctx, KEY_WATCHLIST, list.take(100))
        return saved
    }

    fun clearWatchlist(ctx: Context) {
        prefs(ctx).edit().remove(KEY_WATCHLIST).apply()
    }

    // Continue Watching history
    fun getHistory(ctx: Context): List<MediaItem> =
        readMediaList(prefs(ctx).getString(KEY_HISTORY, null))

    fun upsertHistory(ctx: Context, item: MediaItem) {
        val list = getHistory(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == item.id && it.mediaType == item.mediaType }
        val merged = if (idx >= 0) {
            val prev = list.removeAt(idx)
            item.copy(
                progressSeconds = if (item.progressSeconds > 0) item.progressSeconds else prev.progressSeconds,
                durationSeconds = if (item.durationSeconds > 0) item.durationSeconds else prev.durationSeconds
            )
        } else item
        list.add(0, merged)
        writeMediaList(ctx, KEY_HISTORY, list.take(30))
    }

    fun getSavedStartSeconds(ctx: Context, id: Int, mediaType: String, season: Int, episode: Int): Int {
        val found = getHistory(ctx).firstOrNull { it.id == id && it.mediaType == mediaType } ?: return 0
        if (mediaType == "tv" && (found.season != season || found.episode != episode)) return 0
        if (found.durationSeconds <= 0) return 0
        val ratio = found.progressSeconds / found.durationSeconds
        return if (ratio < 0.94 && found.progressSeconds > 15) found.progressSeconds.toInt() else 0
    }

    fun clearHistory(ctx: Context) {
        prefs(ctx).edit().remove(KEY_HISTORY).apply()
    }

    private fun readMediaList(raw: String?): List<MediaItem> {
        if (raw.isNullOrEmpty()) return emptyList()
        val result = mutableListOf<MediaItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    MediaItem(
                        id = o.optInt("id"),
                        mediaType = o.optString("mediaType", "movie"),
                        title = o.optString("title", "Untitled"),
                        overview = o.optString("overview", ""),
                        posterPath = o.optString("posterPath", ""),
                        backdropPath = o.optString("backdropPath", ""),
                        releaseDate = o.optString("releaseDate", ""),
                        voteAverage = o.optDouble("voteAverage", 0.0),
                        season = o.optInt("season", 1),
                        episode = o.optInt("episode", 1),
                        progressSeconds = o.optDouble("progressSeconds", 0.0),
                        durationSeconds = o.optDouble("durationSeconds", 0.0)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun writeMediaList(ctx: Context, key: String, items: List<MediaItem>) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("mediaType", it.mediaType)
                put("title", it.title)
                put("overview", it.overview)
                put("posterPath", it.posterPath)
                put("backdropPath", it.backdropPath)
                put("releaseDate", it.releaseDate)
                put("voteAverage", it.voteAverage)
                put("season", it.season)
                put("episode", it.episode)
                put("progressSeconds", it.progressSeconds)
                put("durationSeconds", it.durationSeconds)
            })
        }
        prefs(ctx).edit().putString(key, arr.toString()).apply()
    }
}
