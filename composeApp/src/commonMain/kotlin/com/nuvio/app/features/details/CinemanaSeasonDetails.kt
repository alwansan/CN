package com.nuvio.app.features.details

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal suspend fun loadCinemanaSeasonDetails(seriesId: String, season: Int, episodeId: String): MetaDetails? {
    val url = buildAddonResourceUrl(CINEMANA_MANIFEST, "season-details", "series", episodeId)
    val payload = withTimeoutOrNull(15_000) { fetchBuiltinCinemana(url) } ?: return null
    return parseCinemanaSeasonDetails(payload, seriesId, season, episodeId)
}

internal fun parseCinemanaSeasonDetails(payload: String, seriesId: String, season: Int, episodeId: String): MetaDetails? {
    val envelope = Json.parseToJsonElement(payload) as? JsonObject ?: return null
    if ((envelope["seriesId"] as? JsonPrimitive)?.content != seriesId ||
        (envelope["season"] as? JsonPrimitive)?.intOrNull != season
    ) return null
    return MetaDetailsParser.parse(payload).takeIf { it.type == "series" && it.id == episodeId }
}

/** Change season presentation without changing the series, episode list, or playback identity. */
internal fun MetaDetails.withCinemanaSeason(
    preview: CinemanaSeasonPreview?,
    details: MetaDetails?,
): MetaDetails {
    if (preview == null || preview.episodeId == (cinemanaSeriesId ?: id)) return this
    val art = details?.cinemanaOriginalArtwork ?: preview.background
    return copy(
        poster = details?.poster ?: preview.poster ?: art ?: poster,
        background = art ?: details?.background ?: preview.poster ?: background,
        cinemanaOriginalArtwork = art ?: cinemanaOriginalArtwork,
        description = details?.description ?: preview.description ?: description,
        releaseInfo = details?.releaseInfo ?: preview.releaseInfo ?: releaseInfo,
        runtime = details?.runtime ?: preview.runtime ?: runtime,
        imdbRating = details?.imdbRating ?: preview.imdbRating ?: imdbRating,
        cast = details?.cast?.takeIf { it.isNotEmpty() } ?: cast,
        writer = details?.writer ?: writer,
        director = details?.director ?: director,
        genres = details?.genres?.takeIf { it.isNotEmpty() } ?: genres,
        language = details?.language ?: language,
        trailers = details?.trailers?.takeIf { it.isNotEmpty() } ?: trailers,
    )
}

/** Keep the season's layout and credits intact when updating an individual episode. */
internal fun MetaDetails.withCinemanaEpisodeInfo(episode: MetaVideo, details: MetaDetails?): MetaDetails =
    copy(
        description = details?.description ?: episode.overview ?: description,
        releaseInfo = details?.releaseInfo ?: releaseInfo,
        runtime = details?.runtime ?: episode.runtime?.let { "$it min" } ?: runtime,
        imdbRating = details?.imdbRating ?: episode.rating?.toString() ?: imdbRating,
    )

internal data class EpisodePreviewWindow(val episodes: List<MetaVideo>, val firstIndex: Int = 0)

internal fun episodePreviewWindow(episodes: List<MetaVideo>, selectedEpisodeId: String?, count: Int): EpisodePreviewWindow {
    if (episodes.size <= count) return EpisodePreviewWindow(episodes)
    val selectedIndex = episodes.indexOfFirst { it.id == selectedEpisodeId }
    val start = (selectedIndex - count / 2).coerceIn(0, episodes.size - count)
    return EpisodePreviewWindow(episodes.subList(start, start + count), firstIndex = start)
}
