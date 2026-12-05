package com.nuvio.app.features.cinemana

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val cinemanaId = Regex("""alwan\.cinemana:[1-9][0-9]*""")

internal fun MetaDetails.supportsCinemanaDownload(): Boolean =
    type in setOf("movie", "series") && id.matches(cinemanaId)

internal fun MetaVideo.supportsCinemanaDownload(): Boolean = available && id.matches(cinemanaId)

internal fun MetaDetails.cinemanaDownloadEpisodes(): List<MetaVideo> =
    videos.filter(MetaVideo::supportsCinemanaDownload).distinctBy(MetaVideo::id)
        .sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: Int.MAX_VALUE }))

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
            StreamParser.parse(fetchBuiltinCinemana(route), "Cinemana", CINEMANA_STREAM_ADDON_ID)
                .filter { it.cinemanaVariantKey != null && it.playableDirectUrl != null && !it.behaviorHints.hasClearKeys }
                .groupBy { it.cinemanaVariantKey }
                .values.mapNotNull { variants -> variants.distinctBy { it.playableDirectUrl }.singleOrNull() }
                .sortedByDescending { it.cinemanaHeight ?: 0 }
        }.orEmpty()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        emptyList()
    }
}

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
    episodeThumbnail = episode?.thumbnail,
    stream = stream,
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
    val queued: Int = 0,
    val existing: Int = 0,
    val failed: List<CinemanaBatchChoice> = emptyList(),
) {
    val checked: Int get() = queued + existing + failed.size
    val isRunning: Boolean get() = checked < total
}

/** Resolving a batch survives closing details. Downloads themselves belong to the existing durable scheduler. */
internal object CinemanaBatchDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val state = MutableStateFlow<CinemanaBatchProgress?>(null)
    val progress = state.asStateFlow()

    fun start(meta: MetaDetails, profile: Int, choices: List<CinemanaBatchChoice>) {
        if (choices.isEmpty() || profile != ProfileRepository.activeProfileId || state.value?.isRunning == true) return
        var result = CinemanaBatchProgress(meta.id, profile, choices.size)
        state.value = result

        scope.launch {
            // Bound link lookups, keeping their original order when admitting jobs to the video queue.
            for (group in choices.chunked(3)) {
                if (profile != ProfileRepository.activeProfileId) break
                val prepared = coroutineScope {
                    group.map { choice ->
                        async {
                            choice.selectStream(cinemanaDownloadStreams(meta, choice.episode))
                        }
                    }.awaitAll()
                }
                for ((choice, stream) in group.zip(prepared)) {
                    if (profile != ProfileRepository.activeProfileId) break
                    val admission = try {
                        stream?.let { enqueueCinemana(meta, choice.episode, it) }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        null
                    }
                    result = when (admission) {
                        DownloadEnqueueResult.Started, DownloadEnqueueResult.Replaced ->
                            result.copy(queued = result.queued + 1)
                        DownloadEnqueueResult.AlreadySaved -> result.copy(existing = result.existing + 1)
                        else -> result.copy(failed = result.failed + choice)
                    }
                    state.value = result
                }
            }

            // A profile switch leaves the unchecked requests available as failed-only retry.
            if (result.isRunning) {
                state.value = result.copy(failed = result.failed + choices.drop(result.checked))
            }
        }
    }
}
