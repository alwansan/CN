package com.nuvio.app.features.player

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.isCinemanaVideoId

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.debrid.toastMessage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadSubtitles
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.features.servers.ServerPlayback
import com.nuvio.app.features.servers.serverPlaybackMessage
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamLinkCacheRepository
import com.nuvio.app.features.streams.YouTubeStreamResolver
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.youtube_resolution_failed
import org.jetbrains.compose.resources.getString

internal fun PlayerScreenRuntime.resolveDebridForPlayer(
    stream: StreamItem,
    season: Int?,
    episode: Int?,
    onResolved: (StreamItem) -> Unit,
    onStale: () -> Unit,
): Boolean {
    if (!DirectDebridPlaybackResolver.shouldResolveToPlayableStream(stream)) return false
    scope.launch {
        val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(
            stream = stream,
            season = season,
            episode = episode,
        )
        when (resolved) {
            is DirectDebridPlayableResult.Success -> onResolved(resolved.stream)
            else -> {
                resolved.toastMessage()?.let { NuvioToastController.show(it) }
                if (resolved == DirectDebridPlayableResult.Stale) {
                    onStale()
                }
            }
        }
    }
    return true
}

internal fun PlayerScreenRuntime.prepareServerForPlayer(
    stream: StreamItem,
    onPrepared: suspend (StreamItem) -> Unit,
): Boolean {
    if (!stream.needsServerPreparation) return false
    scope.launch {
        runCatching { ServerPlayback.prepare(stream) }
            .onFailure { if (it is CancellationException) throw it }
            .onSuccess { onPrepared(it) }
            .onFailure { NuvioToastController.show(it.serverPlaybackMessage()) }
    }
    return true
}

internal fun PlayerScreenRuntime.resolveYouTubeForPlayer(
    stream: StreamItem,
    onResolved: (StreamItem) -> Unit,
): Boolean {
    if (stream.youTubeIdToResolve == null) return false
    scope.launch {
        val resolved = YouTubeStreamResolver.Default.resolve(stream)
        if (resolved == null) {
            NuvioToastController.show(getString(Res.string.youtube_resolution_failed))
            return@launch
        }
        onResolved(resolved)
    }
    return true
}

internal fun PlayerScreenRuntime.p2pSentinelUrl(infoHash: String, fileIdx: Int?): String =
    "torrent://$infoHash${fileIdx?.let { "?index=$it" }.orEmpty()}"

internal fun PlayerScreenRuntime.isP2pStream(stream: StreamItem): Boolean =
    stream.needsLocalDebridResolve && stream.p2pInfoHash != null

internal fun PlayerScreenRuntime.openExternalSourceUrl(stream: StreamItem): Boolean {
    if (!stream.shouldOpenExternally) return false
    val url = stream.externalOpenUrl ?: return false
    val openExternalUrl = args.onOpenExternalUrl ?: return false
    openExternalUrl(url)
    showSourcesPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
    return true
}

internal fun StreamItem.playerSourceIdentityKey(): String? {
    serverTarget?.let { target -> return "server:${target.item.encode()}:${target.mediaSourceId.orEmpty()}" }
    p2pInfoHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { hash ->
        return "torrent:$hash:${p2pFileIdx ?: -1}"
    }

    clientResolve?.let { resolve ->
        val raw = resolve.stream?.raw
        val keyParts = listOf(
            addonId,
            resolve.service,
            resolve.serviceIndex?.toString(),
            resolve.infoHash?.trim()?.lowercase(),
            resolve.fileIdx?.toString(),
            resolve.magnetUri,
            resolve.torrentName,
            resolve.filename,
            raw?.torrentName,
            raw?.filename,
            raw?.size?.toString(),
            behaviorHints.filename,
            behaviorHints.videoSize?.toString(),
            streamLabel,
            streamSubtitle,
        ).map { it.orEmpty().trim() }
        if (keyParts.any { it.isNotBlank() }) {
            return "resolve:${keyParts.joinToString("|")}"
        }
    }

    behaviorHints.videoHash?.trim()?.takeIf { it.isNotBlank() }?.let { hash ->
        return "hash:$addonId:$hash:${behaviorHints.videoSize ?: ""}:${behaviorHints.filename.orEmpty()}"
    }

    playableDirectUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
        return "url:$url"
    }

    val fallbackParts = listOf(
        addonId,
        addonName,
        streamLabel,
        streamSubtitle.orEmpty(),
        behaviorHints.filename.orEmpty(),
        behaviorHints.videoSize?.toString().orEmpty(),
        sourceName.orEmpty(),
        sources.joinToString(","),
    ).map { it.trim() }
    return fallbackParts
        .takeIf { parts -> parts.any { it.isNotBlank() } }
        ?.joinToString(separator = "|", prefix = "meta:")
}

internal fun PlayerScreenRuntime.stopActiveP2pStream() {
    if (activeTorrentInfoHash != null || p2pResolvedSourceUrl != null) {
        P2pStreamingEngine.stopStream()
    }
    activeTorrentInfoHash = null
    activeTorrentFileIdx = null
    activeTorrentFilename = null
    activeTorrentTrackers = emptyList()
    p2pResolvedSourceUrl = null
    activeStreamFilename = null
}

/**
 * Filename used by the auto engine resolver for a direct stream, mirroring NuvioTV:
 * the stream's `behaviorHints.filename` when present, otherwise the URL path basename
 * (query string stripped, only when it looks like a file with an extension).
 */
internal fun streamPlaybackFilename(stream: StreamItem, url: String): String? =
    stream.behaviorHints.filename?.takeIf { it.isNotBlank() }
        ?: sourceFilenameFromUrl(url)

internal fun sourceFilenameFromUrl(url: String?): String? =
    url?.substringBefore('?')?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() && it.contains('.') }

internal fun PlayerScreenRuntime.saveP2pStreamForReuse(
    stream: StreamItem,
    videoId: String?,
    season: Int?,
    episode: Int?,
) {
    if (!playerSettingsUiState.streamReuseLastLinkEnabled || videoId == null) return
    val infoHash = stream.p2pInfoHash ?: return
    val cacheKey = StreamLinkCacheRepository.contentKey(
        type = contentType ?: parentMetaType,
        videoId = videoId,
        parentMetaId = parentMetaId,
        season = season,
        episode = episode,
    )
    StreamLinkCacheRepository.save(
        contentKey = cacheKey,
        url = "",
        streamName = stream.streamLabel,
        addonName = stream.addonName,
        addonId = stream.addonId,
        requestHeaders = emptyMap(),
        responseHeaders = emptyMap(),
        filename = stream.behaviorHints.filename,
        videoHash = stream.behaviorHints.videoHash,
        videoSize = stream.behaviorHints.videoSize,
        infoHash = infoHash,
        fileIdx = stream.p2pFileIdx,
        sources = stream.sources,
        bingeGroup = stream.behaviorHints.bingeGroup,
        addonLogo = stream.addonLogo,
        streamDescription = stream.streamSubtitle,
    )
}

internal fun PlayerScreenRuntime.switchToP2pSourceStream(stream: StreamItem) {
    val infoHash = stream.p2pInfoHash ?: return
    if (!P2pSettingsRepository.isVisible) return
    if (!P2pSettingsRepository.uiState.value.p2pEnabled) {
        pendingP2pSwitch = PendingPlayerP2pSwitch(stream = stream, episode = null, isAutoPlay = false)
        return
    }
    val currentPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
    flushWatchProgress()
    stopActiveP2pStream()
    saveP2pStreamForReuse(
        stream = stream,
        videoId = activeVideoId,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
    )
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = p2pSentinelUrl(infoHash, stream.p2pFileIdx)
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeTorrentInfoHash = infoHash
    activeTorrentFileIdx = stream.p2pFileIdx
    activeTorrentFilename = stream.behaviorHints.filename
    activeSourceFilename = stream.behaviorHints.filename
    activeTorrentTrackers = stream.p2pTrackers
    activeSourceIdentityKey = stream.playerSourceIdentityKey()
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeInitialPositionMs = currentPositionMs
    activeInitialProgressFraction = null
    showSourcesPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
}

internal fun PlayerScreenRuntime.switchToP2pEpisodeStream(
    stream: StreamItem,
    episode: MetaVideo,
    isAutoPlay: Boolean = false,
) {
    val infoHash = stream.p2pInfoHash ?: return
    if (!P2pSettingsRepository.isVisible) return
    if (!P2pSettingsRepository.uiState.value.p2pEnabled) {
        pendingP2pSwitch = PendingPlayerP2pSwitch(stream = stream, episode = episode, isAutoPlay = isAutoPlay)
        return
    }
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()
    val epVideoId = episode.id
    val resume = resolveEpisodeResume(epVideoId, episode)
    saveP2pStreamForReuse(
        stream = stream,
        videoId = epVideoId,
        season = episode.season,
        episode = episode.episode,
    )
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = p2pSentinelUrl(infoHash, stream.p2pFileIdx)
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeTorrentInfoHash = infoHash
    activeTorrentFileIdx = stream.p2pFileIdx
    activeTorrentFilename = stream.behaviorHints.filename
    activeTorrentTrackers = stream.p2pTrackers
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints)
    applyEpisodeStreamMetadata(stream, episode, resume)
}

internal fun PlayerScreenRuntime.switchToSource(
    stream: StreamItem,
    saveForReuse: Boolean = true,
) {
    if (prepareServerForPlayer(stream) { switchToSource(it) }) return
    // The resolved URL expires after a few hours, so it isn't kept for reuse.
    if (resolveYouTubeForPlayer(stream) { switchToSource(it, saveForReuse = false) }) return
    if (
        resolveDebridForPlayer(
            stream = stream,
            season = activeSeasonNumber,
            episode = activeEpisodeNumber,
            onResolved = { switchToSource(it) },
            onStale = {
                val vid = activeVideoId
                if (vid != null) {
                    PlayerStreamsRepository.loadSources(
                        type = contentType ?: parentMetaType,
                        videoId = vid,
                        season = activeSeasonNumber,
                        episode = activeEpisodeNumber,
                        forceRefresh = true,
                    )
                }
            },
        )
    ) return
    if (isP2pStream(stream)) {
        switchToP2pSourceStream(stream)
        return
    }
    if (openExternalSourceUrl(stream)) return
    val url = stream.playableDirectUrl ?: return
    val sourceIdentityKey = stream.playerSourceIdentityKey()
    if (url == activeSourceUrl) {
        activeSourceIdentityKey = sourceIdentityKey ?: activeSourceIdentityKey
        return
    }
    val currentPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
    flushWatchProgress()
    stopActiveP2pStream()
    val currentVideoId = activeVideoId
    if (saveForReuse && playerSettingsUiState.streamReuseLastLinkEnabled && currentVideoId != null) {
        saveDirectStreamForReuse(stream, url, currentVideoId, activeSeasonNumber, activeEpisodeNumber)
    }
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = sourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeInitialPositionMs = currentPositionMs
    activeInitialProgressFraction = null
    showSourcesPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
}

internal fun rememberExplicitCinemanaQuality(stream: StreamItem) {
    if (stream.addonId != CINEMANA_STREAM_ADDON_ID || stream.playableDirectUrl == null) return
    val height = stream.cinemanaHeight ?: return
    PlayerSettingsRepository.updateCinemana { it.copy(lastHeight = height) }
}

internal fun PlayerScreenRuntime.switchToEpisodeStream(
    stream: StreamItem,
    episode: MetaVideo,
    serverResumeMs: Long? = null,
    saveForReuse: Boolean = true,
) {
    if (isNetworkOffline()) {
        val download = DownloadsRepository.findPlayableDownload(parentMetaId, episode.season, episode.episode, episode.id)
        if (download != null) {
            switchToDownloadedEpisode(download, episode)
            return
        }
    }
    if (prepareServerForPlayer(stream) { switchToEpisodeStream(it, episode, serverResumeMs = newerServerResumeMs(it, episode)) }) return
    if (
        resolveYouTubeForPlayer(stream) { resolved ->
            switchToEpisodeStream(resolved, episode, saveForReuse = false)
        }
    ) return
    if (
        resolveDebridForPlayer(
            stream = stream,
            season = episode.season,
            episode = episode.episode,
            onResolved = { resolvedStream -> switchToEpisodeStream(resolvedStream, episode) },
            onStale = {
                PlayerStreamsRepository.loadEpisodeStreams(
                    type = contentType ?: parentMetaType,
                    videoId = episode.id,
                    season = episode.season,
                    episode = episode.episode,
                    forceRefresh = true,
                )
            },
        )
    ) return
    if (isP2pStream(stream)) {
        switchToP2pEpisodeStream(stream, episode)
        return
    }
    if (openExternalSourceUrl(stream)) return
    val url = stream.playableDirectUrl ?: return
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()
    val epVideoId = episode.id
    val resume = serverResumeMs?.let { EpisodeResume(positionMs = it, fraction = null) } ?: resolveEpisodeResume(epVideoId, episode)
    if (saveForReuse && playerSettingsUiState.streamReuseLastLinkEnabled) {
        saveDirectStreamForReuse(stream, url, epVideoId, episode.season, episode.episode)
    }
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    applyEpisodeStreamMetadata(stream, episode, resume)
}

internal fun PlayerScreenRuntime.switchToDownloadedEpisode(
    downloadItem: DownloadItem,
    episode: MetaVideo,
    keepPlaybackPosition: Boolean = false,
) {
    val localFileUri = DownloadsRepository.playableLocalFileUri(downloadItem) ?: return
    if (localFileUri == activeSourceUrl) {
        showSourcesPanel = false
        showEpisodesPanel = false
        controlsVisible = true
        return
    }
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()

    val fallbackVideoId = buildPlaybackVideoId(
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
        fallbackVideoId = episode.id,
    )
    val resolvedVideoId = activeVideoId?.takeIf { keepPlaybackPosition }
        ?: episode.id.takeIf { it.isNotBlank() } ?: fallbackVideoId
    val resume = when {
        !keepPlaybackPosition -> resolveEpisodeResume(resolvedVideoId, episode)
        initialLoadCompleted -> EpisodeResume(playbackSnapshot.positionMs, null)
        else -> EpisodeResume(activeInitialPositionMs, activeInitialProgressFraction)
    }

    externalSubtitles = DownloadSubtitles.localSubtitles(localFileUri)
    activeSourceUrl = localFileUri
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeSourceIdentityKey = null
    activeSourceFilename = null
    activeStreamTitle = downloadItem.streamTitle.ifBlank {
        episode.title.ifBlank { title }
    }
    activeStreamSubtitle = downloadItem.streamSubtitle
    activeStreamFilename = sourceFilenameFromUrl(localFileUri)
    activeProviderName = downloadItem.providerName.ifBlank { downloadedLabel }
    activeProviderAddonId = downloadItem.providerAddonId
    activeStream = null
    currentStreamBingeGroup = null
    activeSubtitleExtras = null
    currentStreamFilename = null
    currentStreamInfoHash = null
    activeSeasonNumber = episode.season
    activeEpisodeNumber = episode.episode
    if (!keepPlaybackPosition) {
        activeEpisodeTitle = episode.title
        activeEpisodeThumbnail = downloadItem.localEpisodeThumbnail ?: downloadItem.localFrame ?: episode.thumbnail
        activePauseDescription = episode.overview
    }
    activeVideoId = resolvedVideoId
    activeInitialPositionMs = resume.positionMs
    activeInitialProgressFraction = resume.fraction
    if (!keepPlaybackPosition) shouldPlay = true
    controlsVisible = true
}

internal fun PlayerScreenRuntime.tryOfflineDownloadAfterError(message: String): Boolean {
    if (playingLocalFile || (!isNetworkOffline() && "ERROR_CODE_IO_NETWORK_CONNECTION" !in message)) return false
    val downloaded = DownloadsRepository.findPlayableDownload(
        parentMetaId, activeSeasonNumber, activeEpisodeNumber, activeVideoId,
    ) ?: return false
    val episode = MetaVideo(
        id = downloaded.videoId,
        title = downloaded.episodeTitle ?: downloaded.title,
        season = downloaded.seasonNumber,
        episode = downloaded.episodeNumber,
    )
    switchToDownloadedEpisode(downloaded, episode, keepPlaybackPosition = true)
    return playingLocalFile
}

internal fun PlayerScreenRuntime.playNextEpisode(automatic: Boolean = false) {
    val next = nextEpisodeInfo?.takeIf { it.hasAired } ?: return
    playAdjacentEpisode(next, automatic, rewind = false)
}

internal fun PlayerScreenRuntime.previousEpisode(): MetaVideo? {
    val season = activeSeasonNumber ?: return null
    val number = activeEpisodeNumber ?: return null
    return navigationEpisodes.asSequence()
        .filter { (playingLocalFile || it.available) && it.season != null && it.episode != null }
        .filter { it.season!! < season || (it.season == season && it.episode!! < number) }
        .filter { playingLocalFile || PlayerNextEpisodeRules.hasEpisodeAired(it.released) }
        .maxWithOrNull(compareBy<MetaVideo> { it.season }.thenBy { it.episode })
}

internal fun PlayerScreenRuntime.playPreviousEpisode(episode: MetaVideo) {
    playEpisodeFromPlayer(episode, rewind = true)
}

internal fun PlayerScreenRuntime.playEpisodeFromPlayer(episode: MetaVideo, rewind: Boolean = false) {
    val season = episode.season ?: return
    val number = episode.episode ?: return
    if (!rewind && !(playerSettingsUiState.cinemana.autoQuality && isCinemanaVideoId(episode.id))) {
        cancelNextEpisodeAutoPlay()
        showEpisodeSources(episode)
        return
    }
    playAdjacentEpisode(
        NextEpisodeInfo(
            videoId = episode.id,
            season = season,
            episode = number,
            title = episode.title,
            thumbnail = episode.thumbnail,
            overview = episode.overview,
            released = episode.released,
            hasAired = true,
            isWatched = false,
            unairedMessage = null,
        ),
        automatic = false,
        rewind = rewind,
        fromEpisodeList = !rewind,
    )
}

internal fun PlayerScreenRuntime.showEpisodeSources(episode: MetaVideo) {
    PlayerStreamsRepository.clearEpisodeStreams()
    episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
}

internal fun PlayerScreenRuntime.loadEpisodeSources(episode: MetaVideo, forceRefresh: Boolean = false) {
    PlayerStreamsRepository.loadEpisodeStreams(
        type = contentType ?: parentMetaType, videoId = episode.id, season = episode.season,
        episode = episode.episode, forceRefresh = forceRefresh,
    )
}

private fun PlayerScreenRuntime.playAdjacentEpisode(
    target: NextEpisodeInfo, automatic: Boolean, rewind: Boolean, fromEpisodeList: Boolean = false,
) {
    if (fromEpisodeList) {
        cancelNextEpisodeAutoPlay()
        nextEpisodePreloadJob?.cancel()
    } else if (nextEpisodeAutoPlaySearching || nextEpisodeAutoPlayCountdown != null) return
    nextEpisodePreloadTriggered = fromEpisodeList
    val playbackKey = activePlaybackKey
    fun isCurrentRequest(): Boolean = playbackKey == activePlaybackKey &&
        (rewind || fromEpisodeList || nextEpisodeInfo?.videoId == target.videoId) &&
        (!automatic || (
            playerSettingsUiState.streamAutoPlayNextEpisodeEnabled &&
                !nextEpisodeCardDismissed && isAtNextEpisodeThreshold()
            ))
    if (!isCurrentRequest()) return
    rewindEpisodeId = target.videoId.takeIf { rewind }
    if (!fromEpisodeList && playingLocalFile) {
        val episode = navigationEpisodes.firstOrNull { it.id == target.videoId } ?: return
        val download = playerDownloads.forEpisode(episode).maxByOrNull { it.height ?: 0 } ?: return
        switchToDownloadedEpisode(download.item, episode)
        return
    }
    nextEpisodeAutoPlayAutomatic = automatic

    scope.launchPlayerNextEpisodeAutoPlay(
        previousJob = nextEpisodeAutoPlayJob,
        nextEpisodeInfo = target,
        allEpisodes = episodesIncludingDownloads,
        parentMetaId = parentMetaId,
        parentMetaType = parentMetaType,
        contentType = contentType,
        settings = if (rewind || fromEpisodeList) playerSettingsUiState.copy(
            streamAutoPlayNextEpisodeEnabled = true,
            cinemana = playerSettingsUiState.cinemana.copy(immediateNext = true),
        ) else playerSettingsUiState,
        currentStreamBingeGroup = currentStreamBingeGroup,
        onDownloadedEpisodeSelected = { item, episode ->
            if (isCurrentRequest()) switchToDownloadedEpisode(item, episode)
        },
        onEpisodeStreamSelected = { stream, episode ->
            if (isCurrentRequest()) switchToEpisodeStream(stream, episode)
        },
        onManualSelectionRequired = { nextVideo ->
            if (isCurrentRequest()) {
                nextEpisodeCardDismissed = true
                episodeStreamsPanelState = EpisodeStreamsPanelState(
                    showStreams = true,
                    selectedEpisode = nextVideo,
                )
                showEpisodesPanel = true
            }
        },
        onSearchingChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlaySearching = it
        },
        onSourceNameChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlaySourceName = it
        },
        onCountdownChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlayCountdown = it
        },
        onNextEpisodeCardVisibleChanged = {
            if (playbackKey == activePlaybackKey) showNextEpisodeCard = it
        },
        cinemanaQualityOnly = fromEpisodeList,
    )?.let { job ->
        nextEpisodeAutoPlayJob = job
    }
}

internal fun PlayerScreenRuntime.openSourcesPanel() {
    if (activeVideoId == null) return
    showSourcesPanel = true
    showEpisodesPanel = false
    showChaptersPanel = false
    controlsVisible = false
}

internal fun PlayerScreenRuntime.loadCurrentPlayerSources(forceRefresh: Boolean = false) {
    val videoId = activeVideoId ?: return
    PlayerStreamsRepository.loadSources(
        type = contentType ?: parentMetaType, videoId = videoId, season = activeSeasonNumber,
        episode = activeEpisodeNumber, forceRefresh = forceRefresh,
    )
}

internal fun PlayerScreenRuntime.openEpisodesPanel() {
    if (playerMetaVideos.isEmpty()) {
        scope.launch {
            playerMetaVideos = MetaDetailsRepository.fetch(parentMetaType, parentMetaId)?.videos ?: emptyList()
        }
    }
    showEpisodesPanel = true
    showSourcesPanel = false
    showChaptersPanel = false
    controlsVisible = false
}

private data class EpisodeResume(val positionMs: Long, val fraction: Float?)

private fun PlayerScreenRuntime.resetEpisodePanelAndNextEpisodeState() {
    nextEpisodeInfo = null
    showNextEpisodeCard = false
    showSourcesPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    episodeStreamsPanelState = EpisodeStreamsPanelState()
    cancelNextEpisodeAutoPlay()
    cancelNextEpisodePreload()
    PlayerStreamsRepository.clearEpisodeStreams()
}

private fun PlayerScreenRuntime.episodeProgress(epVideoId: String, episode: MetaVideo): WatchProgressEntry? {
    val epResumeVideoId = buildPlaybackVideoId(
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
        fallbackVideoId = epVideoId,
    )
    return WatchProgressRepository.progressForVideo(
        videoId = epVideoId.takeIf { it.isNotBlank() } ?: epResumeVideoId,
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
    )
}

private suspend fun PlayerScreenRuntime.newerServerResumeMs(stream: StreamItem, episode: MetaVideo): Long? =
    ServerPlayback.newerResumePositionMs(stream.playableDirectUrl, episodeProgress(episode.id, episode)?.lastUpdatedEpochMs)

private fun PlayerScreenRuntime.resolveEpisodeResume(epVideoId: String, episode: MetaVideo): EpisodeResume {
    val progress = episodeProgress(epVideoId, episode)
    val rewind = rewindEpisodeId == episode.id
    rewindEpisodeId = null
    if (rewind && progress != null) {
        val lastPosition = progress.lastPositionMs.takeIf { it > 0L }
            ?: progress.durationMs.takeIf { progress.isCompleted && it > 0L }
            ?: 0L
        return EpisodeResume(
            positionMs = (lastPosition - playerSettingsUiState.cinemana.previousRewindSeconds * 1000L).coerceAtLeast(0L),
            fraction = null,
        )
    }
    val epEntry = progress?.takeIf { !it.isCompleted }
    val epResumeFraction = epEntry?.progressPercent
        ?.takeIf { it > 0f }
        ?.let { (it / 100f).coerceIn(0f, 1f) }
    val epResumePositionMs = epEntry?.lastPositionMs?.takeIf { it > 0L } ?: 0L
    return EpisodeResume(positionMs = epResumePositionMs, fraction = epResumeFraction)
}

private fun PlayerScreenRuntime.applyEpisodeStreamMetadata(
    stream: StreamItem,
    episode: MetaVideo,
    resume: EpisodeResume,
) {
    activeSourceIdentityKey = stream.playerSourceIdentityKey()
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, stream.playableDirectUrl.orEmpty())
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeSeasonNumber = episode.season
    activeEpisodeNumber = episode.episode
    activeEpisodeTitle = episode.title
    activeEpisodeThumbnail = episode.thumbnail
    activePauseDescription = episode.overview
    activeVideoId = episode.id
    activeInitialPositionMs = resume.positionMs
    activeInitialProgressFraction = resume.fraction
    shouldPlay = true
    controlsVisible = true
}

internal fun PlayerScreenRuntime.saveDirectStreamForReuse(
    stream: StreamItem,
    url: String,
    videoId: String,
    season: Int?,
    episode: Int?,
) {
    if (stream.serverTarget != null) return
    val cacheKey = StreamLinkCacheRepository.contentKey(
        type = contentType ?: parentMetaType,
        videoId = videoId,
        parentMetaId = parentMetaId,
        season = season,
        episode = episode,
    )
    StreamLinkCacheRepository.save(
        contentKey = cacheKey,
        url = url,
        streamName = stream.streamLabel,
        addonName = stream.addonName,
        addonId = stream.addonId,
        requestHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
        responseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
        filename = stream.behaviorHints.filename,
        videoHash = stream.behaviorHints.videoHash,
        videoSize = stream.behaviorHints.videoSize,
        infoHash = stream.p2pInfoHash,
        fileIdx = stream.p2pFileIdx,
        bingeGroup = stream.behaviorHints.bingeGroup,
        streamType = stream.streamType,
        contentLanguage = contentLanguage,
        addonLogo = stream.addonLogo,
        streamDescription = stream.streamSubtitle,
    )
}
