package com.nuvio.app.features.details

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbService
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Episode and title resources from the IMDb service also used by ParentalGuideRepository. */
internal object ImdbEpisodeApi {
    private const val BASE_URL = "https://api.tiffara.com"
    private const val PAGE_SIZE = 50
    private val imdbId = Regex("tt[0-9]+")
    private val releaseYear = Regex("[0-9]{4}")
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun resolveSeriesId(type: String, id: String, meta: MetaDetails?): String? {
        listOfNotNull(meta?.imdbId, meta?.id, id).forEach { candidate ->
            candidate.substringBefore(':').takeIf(imdbId::matches)?.let { return it }
        }
        val tmdb = id.removePrefix("tmdb:").substringBefore(':').toIntOrNull()
        if (tmdb != null) return TmdbService.tmdbToImdb(tmdb, type)?.takeIf(imdbId::matches)

        // Cinemana can supply MAL links in place of IMDb IDs. Require an exact title and year for this fallback.
        val year = releaseYear.find(meta?.releaseInfo.orEmpty())?.value?.toIntOrNull() ?: return null
        val titles = (meta?.cinemanaOriginalTitles.orEmpty() + meta?.name.orEmpty())
            .filter(String::isNotBlank).distinctBy(::normalizeTitle)
        for (title in titles) {
            val path = "/search/titles?query=${title.encodeURLParameter()}"
            val result = json.decodeFromString<TitleSearchResponse>(httpGetText(BASE_URL + path))
            matchingSeriesId(titles, year, result.titles)?.let { return it }
        }
        return null
    }

    suspend fun loadSeasonRatings(seriesId: String, season: Int, onPage: (Map<Int, Double>) -> Unit) {
        if (!imdbId.matches(seriesId)) return
        val path = "/titles/$seriesId/episodes?season=$season&pageSize=$PAGE_SIZE"
        var token: String? = null
        val usedTokens = mutableSetOf<String>()
        repeat(20) {
            val url = BASE_URL + path + token?.let { "&pageToken=${it.encodeURLParameter()}" }.orEmpty()
            val page = json.decodeFromString<EpisodePage>(httpGetText(url))
            onPage(page.ratingsForSeason(season))
            token = page.nextPageToken?.takeIf { it.isNotBlank() && usedTokens.add(it) } ?: return
        }
    }

    internal fun matchingSeriesId(titles: List<String>, year: Int, candidates: List<SeriesTitle>): String? {
        val acceptedTitles = titles.map(::normalizeTitle).filter(String::isNotEmpty).toSet()
        return candidates.filter { candidate ->
            imdbId.matches(candidate.id) && candidate.startYear == year &&
                candidate.type in setOf("tvSeries", "tvMiniSeries") &&
                listOfNotNull(candidate.primaryTitle, candidate.originalTitle).any { normalizeTitle(it) in acceptedTitles }
        }.map(SeriesTitle::id).distinct().singleOrNull()
    }

    private fun normalizeTitle(title: String): String = title.lowercase().filter(Char::isLetterOrDigit)

    @Serializable
    internal data class SeriesTitle(
        val id: String,
        val type: String,
        val primaryTitle: String? = null,
        val originalTitle: String? = null,
        val startYear: Int? = null,
    )

    @Serializable
    private data class TitleSearchResponse(val titles: List<SeriesTitle> = emptyList())

    @Serializable
    internal data class EpisodePage(
        val episodes: List<Episode> = emptyList(),
        val nextPageToken: String? = null,
    ) {
        fun ratingsForSeason(season: Int): Map<Int, Double> = buildMap {
            for (episode in episodes) {
                if (episode.season?.toIntOrNull() != season) continue
                val number = episode.episodeNumber?.takeIf { it > 0 } ?: continue
                val rating = episode.rating?.aggregateRating?.takeIf { it > 0.0 && it <= 10.0 } ?: continue
                put(number, rating)
            }
        }
    }

    @Serializable
    internal data class Episode(
        val season: String? = null,
        val episodeNumber: Int? = null,
        val rating: EpisodeRating? = null,
    )

    @Serializable
    internal data class EpisodeRating(val aggregateRating: Double? = null)
}
