package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.cinemanaDownloadArtwork
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsParser
import com.nuvio.app.features.details.MetaDetailsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun loadCinemanaEpisodeArtwork(workId: String): MetaDetails? =
    MetaDetailsRepository.peek("series", workId) ?: try {
        withTimeoutOrNull(12_000L) {
            val url = buildAddonResourceUrl(CINEMANA_MANIFEST, "meta", "series", workId)
            val payload = fetchBuiltinCinemana(url)
            withContext(Dispatchers.Default) {
                MetaDetailsParser.parse(payload).takeIf { it.id == workId }
            }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }

internal fun DownloadItem.downloadArtwork(meta: MetaDetails?): List<String> {
    val recovered = meta?.takeIf { it.id == parentMetaId }?.let { work ->
        val episode = work.videos.firstOrNull { it.id == videoId }
            ?: work.videos.firstOrNull { matchesCinemanaEntry(work.id, it.id, it.season, it.episode) }
        episode?.let(work::cinemanaDownloadArtwork)
    }
    return listOfNotNull(episodeThumbnail, recovered, poster, background).filter(String::isNotBlank).distinct()
}
