package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.streams.StreamParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun refreshCinemanaDownloadSource(item: DownloadItem): DownloadItem? {
    val variant = item.cinemanaVariantKey ?: return null
    if (!item.videoId.matches(Regex("alwan\\.cinemana:[1-9][0-9]*")) ||
        item.contentType !in setOf("movie", "series")) return null
    return try {
        withTimeoutOrNull(35_000L) {
            val route = buildAddonResourceUrl(CINEMANA_MANIFEST, "stream", item.contentType, item.videoId)
            val candidates = StreamParser.parse(fetchBuiltinCinemana(route), item.providerName, CINEMANA_STREAM_ADDON_ID)
                .filter { it.cinemanaVariantKey == variant }
                .distinctBy { it.playableDirectUrl }
            val source = candidates.singleOrNull() ?: return@withTimeoutOrNull null
            val url = source.playableDirectUrl ?: return@withTimeoutOrNull null
            val tracks = source.externalSubtitles.associateBy { it.providerTrackId }
            val subtitles = item.sourceSubtitles.map { old ->
                val id = old.providerTrackId ?: return@map old
                tracks[id] ?: return@withTimeoutOrNull null
            }
            item.copy(
                sourceUrl = url,
                sourceHeaders = source.behaviorHints.proxyHeaders?.request.orEmpty(),
                sourceSubtitles = subtitles,
            ).takeUnless { it == item }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }
}
