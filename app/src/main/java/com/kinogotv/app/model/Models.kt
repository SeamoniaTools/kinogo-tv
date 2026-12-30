package com.kinogotv.app.model

import org.json.JSONObject

data class MovieCard(
    val url: String,
    val title: String,
    val posterUrl: String,
    val year: String = "",
    val genre: String = "",
    val rating: String = "",
    val imdbRating: String = "",
    val qualityOrSeries: String = "",
    val isSeries: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("url", url)
        put("title", title)
        put("posterUrl", posterUrl)
        put("year", year)
        put("genre", genre)
        put("rating", rating)
        put("imdbRating", imdbRating)
        put("qualityOrSeries", qualityOrSeries)
        put("isSeries", isSeries)
    }

    companion object {
        fun fromJson(o: JSONObject): MovieCard = MovieCard(
            url = o.optString("url"),
            title = o.optString("title"),
            posterUrl = o.optString("posterUrl"),
            year = o.optString("year"),
            genre = o.optString("genre"),
            rating = o.optString("rating"),
            imdbRating = o.optString("imdbRating"),
            qualityOrSeries = o.optString("qualityOrSeries"),
            isSeries = o.optBoolean("isSeries", false)
        )
    }
}

data class PlayerSource(
    val label: String,
    val sourceKey: String,
    val embedUrl: String,
    val isTrailer: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("label", label)
        put("sourceKey", sourceKey)
        put("embedUrl", embedUrl)
        put("isTrailer", isTrailer)
    }

    companion object {
        fun fromJson(o: JSONObject): PlayerSource = PlayerSource(
            label = o.optString("label"),
            sourceKey = o.optString("sourceKey"),
            embedUrl = o.optString("embedUrl"),
            isTrailer = o.optBoolean("isTrailer", false)
        )
    }
}

data class MovieDetail(
    val url: String,
    val title: String,
    val posterUrl: String,
    val year: String = "",
    val country: String = "",
    val genre: String = "",
    val qualityOrSeries: String = "",
    val kpRating: String = "",
    val imdbRating: String = "",
    val duration: String = "",
    val dubbing: String = "",
    val director: String = "",
    val actors: String = "",
    val description: String = "",
    val sources: List<PlayerSource> = emptyList(),
    val isSeries: Boolean = false
) {
    fun toCard(): MovieCard = MovieCard(
        url = url,
        title = title,
        posterUrl = posterUrl,
        year = year,
        genre = genre,
        rating = when {
            kpRating.isNotBlank() -> "КП $kpRating"
            imdbRating.isNotBlank() -> "IMDb $imdbRating"
            else -> ""
        },
        imdbRating = if (kpRating.isNotBlank() && imdbRating.isNotBlank()) "IMDb $imdbRating" else "",
        qualityOrSeries = qualityOrSeries,
        isSeries = isSeries
    )
}

data class CatalogPage(
    val items: List<MovieCard>,
    val nextPageUrl: String?,
    val efsCookie: String? = null
)

enum class SectionType {
    REMOTE_PATH,
    RANDOM,
    SEARCH,
    FAVORITES,
    HISTORY,
    SETTINGS
}

data class NavSection(
    val id: String,
    val title: String,
    val path: String = "/",
    val type: SectionType = SectionType.REMOTE_PATH,
    val efsPage: String? = null,
    val efsBasePath: String = path,
    val defaultSort: String = "date",
    val presetCountry: String? = null
)

data class SortOption(
    val title: String,
    val efsSortId: String? // null means section default
)

data class GenreFilter(
    val title: String,
    val efsGenreId: Int? // null means all genres in current section
)

data class YearFilter(
    val title: String,
    val years: List<Int> // emptyList() means all years
)

data class WatchEntry(
    val card: MovieCard,
    val positionMs: Long,
    val durationMs: Long,
    val lastBalancerKey: String,
    val updatedAt: Long
) {
    val progressPercent: Int
        get() = if (durationMs > 0) ((positionMs * 100L) / durationMs).toInt().coerceIn(1, 100) else 0

    fun toJson(): JSONObject = JSONObject().apply {
        put("card", card.toJson())
        put("positionMs", positionMs)
        put("durationMs", durationMs)
        put("lastBalancerKey", lastBalancerKey)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): WatchEntry = WatchEntry(
            card = MovieCard.fromJson(o.optJSONObject("card") ?: JSONObject()),
            positionMs = o.optLong("positionMs", 0L),
            durationMs = o.optLong("durationMs", 0L),
            lastBalancerKey = o.optString("lastBalancerKey", ""),
            updatedAt = o.optLong("updatedAt", 0L)
        )
    }
}

data class CapturedStream(
    val streamUrl: String,
    val mimeType: String?, // MimeTypes.APPLICATION_M3U8, APPLICATION_MPD, or null (auto)
    val headers: Map<String, String>,
    val isLocalFile: Boolean = false
)
