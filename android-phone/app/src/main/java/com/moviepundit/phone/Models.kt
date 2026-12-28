package com.moviepundit.phone

data class MediaItem(
    val id: Int,
    val mediaType: String, // "movie" or "tv"
    val title: String,
    val overview: String = "",
    val posterPath: String = "",
    val backdropPath: String = "",
    val releaseDate: String = "",
    val voteAverage: Double = 0.0,
    val voteCount: Int = 0,
    val popularity: Double = 0.0,
    val season: Int = 1,
    val episode: Int = 1,
    val progressSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0
) {
    val year: String
        get() = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else ""

    fun weightedRating(meanC: Double = 6.7, minVotesM: Double = 250.0): Double {
        if (voteCount <= 0) return meanC * 0.5
        val v = voteCount.toDouble()
        return (v / (v + minVotesM)) * voteAverage + (minVotesM / (v + minVotesM)) * meanC
    }

    val posterUrl: String
        get() = if (posterPath.isNotEmpty()) "https://image.tmdb.org/t/p/w342$posterPath" else ""

    val backdropUrl: String
        get() = if (backdropPath.isNotEmpty()) "https://image.tmdb.org/t/p/w1280$backdropPath" else posterUrl
}

data class MediaDetails(
    val item: MediaItem,
    val tagline: String = "",
    val runtimeMinutes: Int = 0,
    val numberOfSeasons: Int = 0,
    val genres: List<String> = emptyList(),
    val seasonNumbers: List<Int> = emptyList(),
    val similar: List<MediaItem> = emptyList()
)

data class EpisodeItem(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val name: String,
    val overview: String,
    val stillPath: String,
    val runtime: Int
) {
    val stillUrl: String
        get() = if (stillPath.isNotEmpty()) "https://image.tmdb.org/t/p/w300$stillPath" else ""
}

data class StreamProvider(
    val id: String,
    val name: String,
    val tag: String,
    val defaultBaseUrl: String,
    val movieTemplate: String,
    val tvTemplate: String,
    var baseUrl: String = defaultBaseUrl,
    var enabled: Boolean = true
) {
    fun buildUrl(mediaType: String, tmdbId: Int, season: Int = 1, episode: Int = 1, startAt: Int = 0): String {
        val cleanBase = baseUrl.trimEnd('/')
        val tpl = if (mediaType == "tv") tvTemplate else movieTemplate
        var url = tpl
            .replace("{base}", cleanBase)
            .replace("{id}", tmdbId.toString())
            .replace("{season}", season.toString())
            .replace("{episode}", episode.toString())
        if (id == "vidlink" && startAt > 15) {
            url += (if (url.contains("?")) "&" else "?") + "startAt=$startAt"
        }
        return url
    }
}

enum class AdBlockMode(val label: String) {
    STRICT("STRICT"),
    STANDARD("STD"),
    OFF("OFF");

    fun next(): AdBlockMode = when (this) {
        STRICT -> STANDARD
        STANDARD -> OFF
        OFF -> STRICT
    }
}
