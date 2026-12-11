package com.nuvio.app.features.player

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cn_player_downloaded
import org.jetbrains.compose.resources.stringResource

internal const val PLAYER_DOWNLOAD_ADDON = "cn:player-downloads"

internal data class PlayerDownloadFilterContext(
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val local: Boolean,
)

internal val PlayerScreenRuntime.downloadFilterContext: PlayerDownloadFilterContext
    get() = PlayerDownloadFilterContext(activeVideoId, activeSeasonNumber, activeEpisodeNumber, playingLocalFile)

internal fun onlyShowPlayerDownloads(
    hasDownloads: Boolean,
    preferred: Boolean,
    local: Boolean,
    enabledForCurrentStream: Boolean,
): Boolean = hasDownloads && preferred && (local || enabledForCurrentStream)

private val savedQualityLabel = Regex("""(?<!\d)(\d{3,4})p\b""", RegexOption.IGNORE_CASE)

internal data class PlayerDownload(val item: DownloadItem, val uri: String, val measuredHeight: Int? = null) {
    val height: Int?
        get() = item.cinemanaHeight ?: item.streamTitle.trim().toIntOrNull()?.takeIf { it in 120..8640 }
            ?: sequenceOf(item.streamTitle, item.streamSubtitle, item.fileName)
                .firstNotNullOfOrNull { label -> label?.let { savedQualityLabel.find(it) }?.groupValues?.get(1)?.toIntOrNull() }
            ?: measuredHeight

    fun matches(videoId: String?, season: Int?, episode: Int?): Boolean =
        when {
            season != null && episode != null ->
                (item.seasonNumber == season && item.episodeNumber == episode) ||
                    (!videoId.isNullOrBlank() && item.videoId == videoId)
            else -> !item.isEpisode && (videoId.isNullOrBlank() || item.videoId == videoId || item.parentMetaId == videoId)
        }

    fun episode(): MetaVideo = MetaVideo(
        id = item.videoId,
        title = item.episodeTitle ?: item.title,
        season = item.seasonNumber,
        episode = item.episodeNumber,
        thumbnail = item.episodeThumbnail ?: item.poster,
    )
}

internal fun List<PlayerDownload>.forEpisode(episode: MetaVideo): List<PlayerDownload> =
    filter { it.matches(episode.id, episode.season, episode.episode) }

internal fun episodesIncludingDownloads(episodes: List<MetaVideo>, downloads: List<PlayerDownload>): List<MetaVideo> =
    episodes + downloads.asSequence()
        .filter { it.item.isEpisode }
        .distinctBy { it.item.seasonNumber to it.item.episodeNumber }
        .filter { download -> episodes.none { download.matches(it.id, it.season, it.episode) } }
        .map(PlayerDownload::episode)
        .toList()

internal val PlayerScreenRuntime.episodesIncludingDownloads: List<MetaVideo>
    get() = episodesIncludingDownloads(playerMetaVideos, playerDownloads)

internal val PlayerScreenRuntime.navigationEpisodes: List<MetaVideo>
    get() = if (playingLocalFile) {
        downloadedNavigationEpisodes(episodesIncludingDownloads, playerDownloads, activeSeasonNumber, activeEpisodeNumber)
    } else episodesIncludingDownloads

internal fun downloadedNavigationEpisodes(
    episodes: List<MetaVideo>, downloads: List<PlayerDownload>, currentSeason: Int?, currentEpisode: Int?,
): List<MetaVideo> = episodes.filter { episode ->
    (episode.season == currentSeason && episode.episode == currentEpisode) ||
        downloads.any { it.matches(episode.id, episode.season, episode.episode) }
}

internal fun StreamsUiState.withPlayerDownloads(
    downloads: List<PlayerDownload>,
    onlyDownloaded: Boolean,
    downloadedLabel: String,
): StreamsUiState {
    val local = downloads.distinctBy(PlayerDownload::uri).sortedByDescending { it.height ?: 0 }.map { download ->
        StreamItem(
            name = download.height?.let { "${it}p" } ?: download.item.streamTitle.ifBlank { download.item.fileName },
            description = download.item.streamSubtitle,
            url = download.uri,
            addonId = PLAYER_DOWNLOAD_ADDON,
            addonName = downloadedLabel,
            cinemanaHeight = download.height,
        )
    }
    val localGroup = AddonStreamGroup(downloadedLabel, PLAYER_DOWNLOAD_ADDON, local).takeIf { local.isNotEmpty() }
    if (onlyDownloaded) return StreamsUiState(groups = listOfNotNull(localGroup))
    val onlineGroups = groups.map { group ->
        group.copy(streams = group.streams.filterNot { stream ->
            downloads.any { download ->
                val variant = download.item.cinemanaVariantKey?.takeUnless { it.startsWith("cp:") }
                val height = download.height
                stream.addonId == CINEMANA_STREAM_ADDON_ID && when {
                    variant != null && stream.cinemanaVariantKey != null -> variant == stream.cinemanaVariantKey
                    else -> height != null && height == stream.cinemanaHeight
                }
            }
        })
    }
    return copy(
        groups = listOfNotNull(localGroup) + onlineGroups,
        selectedFilter = selectedFilter.takeUnless { it == PLAYER_DOWNLOAD_ADDON && localGroup == null },
    )
}

@Composable
internal fun PlayerDownloadedIcon(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Rounded.DownloadDone,
        contentDescription = stringResource(Res.string.cn_player_downloaded),
        tint = MaterialTheme.nuvio.colors.textPrimary,
        modifier = modifier.size(19.dp),
    )
}

@Composable
internal fun PlayerDownloadFilter(label: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    DialogOption(
        text = label, selected = checked, onClick = { onChanged(!checked) },
        role = androidx.compose.ui.semantics.Role.Checkbox,
    )
}
