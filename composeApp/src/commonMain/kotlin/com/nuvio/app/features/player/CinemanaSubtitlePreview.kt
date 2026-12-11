package com.nuvio.app.features.player

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

internal interface EmbeddedSubtitlePreviewReader {
    suspend fun read(url: String, headers: Map<String, String>, index: Int, windowStartMs: Long?): List<SubtitleSyncCue>
}

@Composable
internal expect fun rememberEmbeddedSubtitlePreviewReader(): EmbeddedSubtitlePreviewReader?

internal data class CinemanaPreviewTrackLock(val choice: CinemanaSubtitleChoice?) {
    fun resolve(choices: List<CinemanaSubtitleChoice>): CinemanaSubtitleChoice? =
        choice?.let { findCinemanaSubtitleAfterSourceChange(it, choices) }
}

@Composable
internal fun CenterSubtitlePreviewRow(
    listState: LazyListState,
    anchorIndex: Int,
    following: Boolean,
    anchorCue: SubtitleSyncCue? = null,
) {
    LaunchedEffect(listState, anchorIndex, following, anchorCue) {
        if (!following || anchorIndex < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == anchorIndex }) {
            if (visible.isNotEmpty() && anchorIndex in visible.first().index - 1..visible.last().index + 1) {
                listState.animateScrollToItem(anchorIndex)
            } else {
                listState.scrollToItem(anchorIndex)
            }
        }
        fun distanceToCenter(): Float? {
            val layout = listState.layoutInfo
            val row = layout.visibleItemsInfo.firstOrNull { it.index == anchorIndex } ?: return null
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
            return row.offset + row.size / 2f - center
        }
        snapshotFlow { distanceToCenter() }.filterNotNull().collect {
            // Re-measure after an animation or viewport change; a queued offset can be stale.
            val distance = distanceToCenter() ?: return@collect
            if (abs(distance) >= 1f) listState.animateScrollBy(distance, tween(durationMillis = 220))
        }
    }
}

internal fun List<SubtitleSyncCue>.lastStartedPreviewRow(positionMs: Long): Int {
    var selected = -1
    var lastStart = Long.MIN_VALUE
    forEachIndexed { index, cue ->
        if (cue.startTimeMs <= positionMs && cue.startTimeMs > lastStart) {
            selected = index
            lastStart = cue.startTimeMs
        }
    }
    return selected
}

@Composable
internal fun PlayerScreenRuntime.CinemanaSubtitlePreview(
    choices: List<CinemanaSubtitleChoice>,
    selected: CinemanaSubtitleChoice?,
    files: CinemanaSubtitleFiles?,
    trackLock: CinemanaPreviewTrackLock?,
    onTrackLockChange: (CinemanaPreviewTrackLock?) -> Unit,
) {
    var chooseTrack by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val appearance = playerSettingsUiState.cinemana.subtitlePreview
    val colors = MaterialTheme.nuvio.colors
    val choice = if (trackLock == null) selected else trackLock.resolve(choices)
    val external = choice?.external
    val embedded = choice?.internal
    val embeddedReader = rememberEmbeddedSubtitlePreviewReader()
    val timingOffset = subtitleDelayMs.toLong() +
        (if (external?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true) followedSubtitleDelayMs else 0)
    val playbackPosition = scrubbingPositionMs ?: playbackSnapshot.positionMs
    val position = (playbackPosition - timingOffset).coerceAtLeast(0L)
    var browsedPosition by remember(activePlaybackKey, choice?.key) { mutableStateOf<Long?>(null) }
    val listPosition = browsedPosition ?: position
    val isActiveTrack = choice != null && choice.key == selected?.key
    // Keep one bounded seek window while scrubbing or locking to an online embedded track.
    val windowStart = if (embedded != null && !playingLocalFile) {
        (listPosition / 20_000L * 20_000L - 10_000L).coerceAtLeast(0L)
    } else null
    val cueCache = remember(activePlaybackKey) { linkedMapOf<Pair<String, Long?>, List<SubtitleSyncCue>>() }
    val cacheKey = choice?.key?.let { it to windowStart }
    var cues by remember(activePlaybackKey, cacheKey) { mutableStateOf(cacheKey?.let(cueCache::get)) }
    var lastWindow by remember(activePlaybackKey, choice?.key) { mutableStateOf(emptyList<SubtitleSyncCue>()) }
    var lastFollowedCue by remember(activePlaybackKey, choice?.key) { mutableStateOf<SubtitleSyncCue?>(null) }
    var loading by remember(activePlaybackKey, cacheKey) { mutableStateOf(false) }
    LaunchedEffect(activePlaybackKey, cacheKey) {
        if (choice == null) return@LaunchedEffect
        if (cues != null) {
            lastWindow = cues.orEmpty()
            return@LaunchedEffect
        }
        loading = true
        try {
            val loaded = if (external != null) {
                val url = external.url
                val headers = externalSubtitles.firstOrNull { it.url == url }?.headers.orEmpty()
                val body = if (url.startsWith("file:") || url.startsWith("content:")) {
                    files?.readLocalSubtitle(url)
                } else {
                    withTimeoutOrNull(12_000L) { httpGetTextWithHeaders(url = url, headers = headers) }
                }
                withContext(Dispatchers.Default) {
                    body?.let { PlayerSubtitleCueParser.parse(it, url) }.orEmpty()
                }
            } else {
                embedded?.let { embeddedReader?.read(activeSourceUrl, activeSourceHeaders, it.index, windowStart) }.orEmpty()
            }
            if (loaded.isNotEmpty() && cacheKey != null) {
                cueCache[cacheKey] = loaded
                if (cueCache.size > 8) cueCache.remove(cueCache.keys.first())
            }
            lastWindow = loaded
            cues = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            cues = emptyList()
        } finally {
            loading = false
        }
    }
    val windowLines = cues ?: lastWindow.takeIf { browsedPosition == null }.orEmpty()
    val carriedCue = lastFollowedCue?.takeIf { windowStart != null && browsedPosition == null && it.startTimeMs <= position }
    val lines = remember(windowLines, carriedCue) {
        if (carriedCue != null && (windowLines.isEmpty() || carriedCue.startTimeMs < windowLines.first().startTimeMs)) {
            listOf(carriedCue) + windowLines
        } else {
            windowLines
        }
    }
    val activeIndex = lines.lastStartedPreviewRow(position)
    val activeCue = lines.getOrNull(activeIndex)
    LaunchedEffect(activeCue, browsedPosition, windowStart) {
        if (windowStart != null && browsedPosition == null) lastFollowedCue = activeCue
    }
    val listState = key(activePlaybackKey, choice?.key) { rememberLazyListState() }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var manuallyScrolled by remember(activePlaybackKey, choice?.key) { mutableStateOf(false) }
    LaunchedEffect(dragged, activePlaybackKey, choice?.key) {
        if (dragged) {
            manuallyScrolled = true
            if (windowStart != null && browsedPosition == null) browsedPosition = position
        }
    }
    val anchorIndex = if (browsedPosition == null && activeIndex >= 0) activeIndex else
        lines.indexOfFirst { it.startTimeMs >= listPosition }.takeIf { it >= 0 } ?: lines.lastIndex
    val previewTitle = stringResource(Res.string.cn_subtitle_preview)
    val settingsTitle = stringResource(Res.string.cn_subtitle_preview_settings)
    val timeStyle = appearance.time.previewStyle(MaterialTheme.typography.bodySmall)
    val timeColor = opaquePreviewColor(appearance.time.color, colors.textSecondary)
    val dialogueStyle = appearance.dialogue.previewStyle(MaterialTheme.typography.bodyLarge)
    val dialogueColor = opaquePreviewColor(appearance.dialogue.color, colors.textPrimary)
    PlayerSidePanel(
        visible = true,
        onDismiss = { showSubtitlePreview = false },
        physicalRight = true,
        widthFraction = appearance.widthPercent / 100f,
        minimumWidth = 54.dp,
        transparency = appearance.transparency / 100f,
        background = opaquePreviewColor(appearance.background, colors.surfaceElevated),
    ) {
        if (appearance.widthPercent < 15) {
            IconButton(onClick = { showSettings = true }) { Icon(Icons.Rounded.Settings, settingsTitle) }
            return@PlayerSidePanel
        }
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PlayerPanelHeader(
                previewTitle,
                titleStyle = appearance.title.previewStyle(MaterialTheme.typography.headlineSmall),
                titleColor = opaquePreviewColor(appearance.title.color, colors.textPrimary),
            ) {
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Rounded.Settings, settingsTitle) }
            }
            Text(
                "${(choice ?: trackLock?.choice)?.displayName() ?: stringResource(Res.string.cn_subtitle_none)} · ${formatPlaybackTime(playbackPosition)}",
                style = timeStyle,
                color = timeColor,
            )
            if (lines.isEmpty()) {
                val liveText = if (isActiveTrack && scrubbingPositionMs == null) {
                    playerController?.currentSubtitleText().orEmpty().lineSequence()
                        .map(PlayerSubtitleCueParser::plainPreviewText).filter(String::isNotBlank)
                        .distinct().joinToString("\n")
                } else ""
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        liveText.ifBlank { stringResource(
                            when {
                                loading -> Res.string.cn_subtitle_scanning
                                choice != null || trackLock?.choice != null -> Res.string.cn_subtitle_preview_unavailable
                                else -> Res.string.cn_subtitle_preview_empty
                            },
                        ) },
                        style = dialogueStyle,
                        color = dialogueColor,
                    )
                }
            } else {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    CenterSubtitlePreviewRow(listState, anchorIndex, !manuallyScrolled && !dragged, lines.getOrNull(anchorIndex))
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(vertical = maxHeight / 2),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(lines) { index, cue ->
                            val target = (cue.startTimeMs + timingOffset).coerceIn(
                                0L, playbackSnapshot.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
                            )
                            DialogOption(
                                text = cue.text,
                                description = formatPlaybackTime(target),
                                selected = index == activeIndex,
                                textStyle = dialogueStyle,
                                descriptionStyle = timeStyle,
                                textColor = dialogueColor,
                                descriptionColor = timeColor,
                                backgroundOpacity = 1f - appearance.transparency / 100f,
                                onClick = {
                                    val allowed = if (isPartyControlLocked) ownSeekTarget(target) else target
                                    if (allowed != null) {
                                        playerController?.seekTo(allowed)
                                        scheduleProgressSyncAfterSeek()
                                        publishPartyPlayback(positionMs = allowed)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (windowStart != null) {
                    SubtitleTextAction(stringResource(Res.string.cn_preview_earlier), onClick = {
                        manuallyScrolled = false
                        browsedPosition = (listPosition - 20_000L).coerceAtLeast(0L)
                    })
                    SubtitleTextAction(stringResource(Res.string.cn_preview_later), onClick = {
                        manuallyScrolled = false
                        browsedPosition = (listPosition + 20_000L).coerceAtMost(
                            (playbackSnapshot.durationMs - timingOffset).coerceAtLeast(0L),
                        )
                    })
                }
                if (browsedPosition != null || manuallyScrolled) SubtitleTextAction(
                    stringResource(Res.string.cn_preview_current), onClick = {
                        browsedPosition = null
                        manuallyScrolled = false
                    },
                )
                SubtitleTextAction(
                    stringResource(if (trackLock == null) Res.string.cn_subtitle_preview_lock else Res.string.cn_subtitle_preview_follow),
                    onClick = {
                        onTrackLockChange(if (trackLock == null) CinemanaPreviewTrackLock(selected) else null)
                    },
                )
                SubtitleTextAction(stringResource(Res.string.compose_player_subtitles), onClick = { chooseTrack = true })
                SubtitleTextAction(stringResource(Res.string.action_done), onClick = { showSubtitlePreview = false })
            }
        }
    }
    if (showSettings) CinemanaSubtitlePreviewSettings(appearance, onDismiss = { showSettings = false })
    if (chooseTrack) {
        CinemanaSubtitleTrackDialog(choices, choice?.key, { chooseTrack = false }) {
            onTrackLockChange(CinemanaPreviewTrackLock(it))
            chooseTrack = false
        }
    }
}
