package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.cinemana.isCinemanaVideoId
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

internal suspend fun refreshCinemanaDownloadSource(item: DownloadItem): DownloadItem? {
    val variant = item.cinemanaVariantKey ?: return null
    if (!isCinemanaVideoId(item.videoId) ||
        item.contentType !in setOf("movie", "series")) return null
    return try {
        withTimeoutOrNull(35_000L) {
            val route = buildAddonResourceUrl(CINEMANA_MANIFEST, "stream", item.contentType, item.videoId)
            val candidates = StreamParser.parse(fetchBuiltinCinemana(route), item.providerName, CINEMANA_STREAM_ADDON_ID)
                .filter { it.cinemanaVariantKey == variant }
                .distinctBy { it.playableDirectUrl }
            val source = candidates.singleOrNull() ?: return@withTimeoutOrNull null
            val url = source.playableDirectUrl ?: return@withTimeoutOrNull null
            val subtitles = refreshCinemanaSubtitleSources(
                item.videoId, item.sourceSubtitles, source.externalSubtitles,
            ) ?: return@withTimeoutOrNull null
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

internal fun refreshCinemanaSubtitleSources(
    videoId: String,
    saved: List<StreamSubtitle>,
    fresh: List<StreamSubtitle>,
): List<StreamSubtitle>? {
    val tracks = fresh.associateBy(StreamSubtitle::providerTrackId)
    val legacyTrackId by lazy {
        // The old QuickJS bridge dropped everything after the native video ID.
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(videoId.substringAfter(':').encodeToByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        "alwan.cinemana:subtitle:$hash"
    }
    return saved.map { old ->
        val id = old.providerTrackId ?: return@map old
        val replacement = tracks[id] ?: run {
            if (id != legacyTrackId) return null
            val path = old.url.toHttpUrlOrNull()?.newBuilder()?.query(null)?.fragment(null)?.build() ?: return null
            fresh.singleOrNull { candidate ->
                candidate.containerLanguage == old.containerLanguage &&
                    candidate.subtitleFormat == old.subtitleFormat &&
                    candidate.url.toHttpUrlOrNull()?.newBuilder()?.query(null)?.fragment(null)?.build() == path
            } ?: return null
        }
        // A restarted Rust job must retain its original subtitle IDs and mux metadata.
        old.copy(url = replacement.url, headers = replacement.headers)
    }
}
