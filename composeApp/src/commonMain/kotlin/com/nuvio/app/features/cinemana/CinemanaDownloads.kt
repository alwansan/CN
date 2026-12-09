package com.nuvio.app.features.cinemana

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

private val cinemanaId = Regex("""alwan\.cinemana:[1-9][0-9]*""")

internal fun MetaDetails.supportsCinemanaDownload(): Boolean =
    type in setOf("movie", "series") && id.matches(cinemanaId)

internal fun MetaVideo.supportsCinemanaDownload(): Boolean = available && id.matches(cinemanaId)

internal fun MetaDetails.cinemanaDownloadEpisodes(): List<MetaVideo> =
    videos.filter(MetaVideo::supportsCinemanaDownload).distinctBy(MetaVideo::id)
        .sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: Int.MAX_VALUE }))

internal fun MetaDetails.cinemanaDownloadArtwork(episode: MetaVideo): String? =
    episode.thumbnail?.takeIf(String::isNotBlank) ?: episode.season?.let(cinemanaSeasonPreviews::get)?.let { season ->
        season.poster?.takeIf(String::isNotBlank) ?: season.background?.takeIf(String::isNotBlank)
    }

internal suspend fun cinemanaDownloadStreams(
    meta: MetaDetails,
    episode: MetaVideo?,
    includeSubtitles: Boolean = true,
): List<StreamItem> {
    val id = episode?.id ?: meta.defaultVideoId ?: meta.id
    if (!meta.supportsCinemanaDownload() || !id.matches(cinemanaId)) return emptyList()
    return try {
        withTimeoutOrNull(35_000L) {
            val resource = if (includeSubtitles) "stream" else "qualities"
            val route = buildAddonResourceUrl(CINEMANA_MANIFEST, resource, meta.type, id)
            parseCinemanaDownloadStreams(fetchBuiltinCinemana(route))
        }.orEmpty()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        emptyList()
    }
}

internal fun parseCinemanaDownloadStreams(payload: String): List<StreamItem> =
    StreamParser.parse(payload, "Cinemana", CINEMANA_STREAM_ADDON_ID)
        .filter { it.cinemanaVariantKey != null && it.playableDirectUrl != null && !it.behaviorHints.hasClearKeys }
        .distinctBy { it.cinemanaVariantKey }
        .sortedByDescending { it.cinemanaHeight ?: 0 }

/** Best prefers the highest known resolution; a chosen resolution caps fallback quality. */
internal fun pickCinemanaBatchStream(streams: List<StreamItem>, maxHeight: Int?): StreamItem? {
    if (maxHeight == null) return streams.maxByOrNull { it.cinemanaHeight ?: 0 }
    return streams.filter { it.cinemanaHeight?.let { height -> height <= maxHeight } == true }
        .maxByOrNull { checkNotNull(it.cinemanaHeight) }
}

/** The single-download sheet offers one choice per resolution plus the original, if identifiable only as such. */
internal fun cinemanaSingleDownloadChoices(streams: List<StreamItem>): List<StreamItem> =
    streams.sortedByDescending { it.cinemanaHeight ?: 0 }.distinctBy { it.cinemanaHeight }

internal fun cinemanaQualityHeights(streams: Sequence<StreamItem>): List<Int> =
    streams.mapNotNull(StreamItem::cinemanaHeight).distinct().sortedDescending().toList()

internal suspend fun cinemanaDownloadSize(stream: StreamItem): Long? {
    stream.behaviorHints.videoSize?.takeIf { it > 0 }?.let { return it }
    val url = stream.playableDirectUrl ?: return null
    val headers = stream.behaviorHints.proxyHeaders?.request.orEmpty()
        .filterKeys { !it.equals("range", ignoreCase = true) } + ("Range" to "bytes=0-0")
    return try {
        withTimeoutOrNull(8_000L) {
            val response = httpRequestRaw("GET", url, headers, "", maxResponseBodyBytes = 1)
            val length = when (response.status) {
                206 -> response.headers["content-range"]?.substringAfterLast('/', "")
                200 -> response.headers["content-length"]
                else -> null
            }
            length?.trim()?.toLongOrNull()?.takeIf { it > 0 }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }
}

internal fun MetaVideo.cinemanaDownloadCode(): String? {
    val number = episode?.takeIf { it >= 0 } ?: return null
    val episodeCode = "E${number.toString().padStart(2, '0')}"
    val seasonNumber = season?.takeIf { it >= 0 } ?: return episodeCode
    return "S${seasonNumber.toString().padStart(2, '0')} $episodeCode"
}

internal fun enqueueCinemana(
    meta: MetaDetails,
    episode: MetaVideo?,
    stream: StreamItem,
    orderedBatch: String? = null,
): DownloadEnqueueResult = DownloadsRepository.enqueueFromStream(
    contentType = meta.type,
    videoId = episode?.id ?: meta.defaultVideoId ?: meta.id,
    parentMetaId = meta.id,
    parentMetaType = meta.type,
    title = meta.name,
    logo = meta.logo,
    poster = meta.poster,
    background = meta.background,
    seasonNumber = episode?.season,
    episodeNumber = episode?.episode,
    episodeTitle = episode?.title,
    episodeThumbnail = episode?.let(meta::cinemanaDownloadArtwork),
    stream = stream,
    cinemanaOrderedBatch = orderedBatch,
)

internal data class CinemanaBatchChoice(
    val episode: MetaVideo,
    val maxHeight: Int?,
    val exactHeight: Boolean = false,
) {
    fun selectStream(streams: List<StreamItem>): StreamItem? =
        if (exactHeight) streams.firstOrNull { it.cinemanaHeight == maxHeight }
        else pickCinemanaBatchStream(streams, maxHeight)
}

internal data class CinemanaBatchProgress(
    val metaId: String,
    val profile: Int,
    val total: Int,
    val title: String = "",
    val queued: Int = 0,
    val existing: Int = 0,
    val failed: List<CinemanaBatchChoice> = emptyList(),
    val waitingToRetry: Boolean = false,
    val id: String = "",
) {
    val checked: Int get() = queued + existing + failed.size
    val isRunning: Boolean get() = checked < total
}

internal const val CINEMANA_METADATA_WAVE = 100

internal expect object CinemanaBatchDownloads {
    val progress: StateFlow<CinemanaBatchProgress?>
    suspend fun start(meta: MetaDetails, profile: Int, choices: List<CinemanaBatchChoice>): String?
}
