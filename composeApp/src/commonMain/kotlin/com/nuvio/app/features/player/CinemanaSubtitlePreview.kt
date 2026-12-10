package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal interface EmbeddedSubtitlePreviewReader {
    suspend fun read(url: String, headers: Map<String, String>, index: Int, windowStartMs: Long?): List<SubtitleSyncCue>
}

@Composable
internal expect fun rememberEmbeddedSubtitlePreviewReader(): EmbeddedSubtitlePreviewReader?

@Composable
internal fun PlayerScreenRuntime.CinemanaSubtitlePreview(
    choices: List<CinemanaSubtitleChoice>,
    selected: CinemanaSubtitleChoice?,
    files: CinemanaSubtitleFiles?,
) {
    var followsSelection by remember { mutableStateOf(true) }
    var fixedKey by remember { mutableStateOf<String?>(null) }
    var chooseTrack by remember { mutableStateOf(false) }
    val choice = if (followsSelection) selected else choices.firstOrNull { it.key == fixedKey }
    val external = choice?.external
    val embedded = choice?.internal
    val embeddedReader = rememberEmbeddedSubtitlePreviewReader()
    val timingOffset = subtitleDelayMs.toLong() +
        (if (external?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true) followedSubtitleDelayMs else 0)
    val playbackPosition = scrubbingPositionMs ?: playbackSnapshot.positionMs
    val position = (playbackPosition - timingOffset).coerceAtLeast(0L)
    val isActiveTrack = choice != null && choice.key == selected?.key
    val liveText = if (isActiveTrack && scrubbingPositionMs == null) playerController?.currentSubtitleText().orEmpty() else ""
    // Keep one bounded seek window while scrubbing or locking to an online embedded track.
    val windowStart = if (embedded != null && !playingLocalFile) (position / 20_000L * 20_000L - 10_000L).coerceAtLeast(0L) else null
    val cueCache = remember(activePlaybackKey) { linkedMapOf<Pair<String, Long?>, List<SubtitleSyncCue>>() }
    val cacheKey = choice?.key?.let { it to windowStart }
    var cues by remember(activePlaybackKey, cacheKey) { mutableStateOf(cacheKey?.let(cueCache::get)) }
    var loading by remember(activePlaybackKey, cacheKey) { mutableStateOf(false) }
    LaunchedEffect(activePlaybackKey, cacheKey) {
        if (choice == null) return@LaunchedEffect
        if (cues != null) return@LaunchedEffect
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
            cues = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            cues = emptyList()
        } finally {
            loading = false
        }
    }
    val exact = liveText.ifBlank {
        cues.orEmpty().asSequence()
            .filter { position >= it.startTimeMs && position < it.endTimeMs }
            .map { it.text }.distinct().joinToString("\n")
    }
    val nearest = if (exact.isBlank()) cues.orEmpty().minByOrNull {
        kotlin.math.abs(it.startTimeMs - position)
    }?.takeIf { kotlin.math.abs(it.startTimeMs - position) <= 12_000L } else null
    Box(Modifier.fillMaxSize().padding(top = 22.dp, start = 14.dp, end = 14.dp)) {
        Column(
            modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 440.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text("${choice?.displayName() ?: stringResource(Res.string.cn_subtitle_none)} · ${formatPlaybackTime(playbackPosition)}", color = Color.White)
            if (nearest != null) Text(
                stringResource(Res.string.cn_preview_nearest, formatPlaybackTime((nearest.startTimeMs + timingOffset).coerceAtLeast(0L))),
                color = Color.White.copy(alpha = 0.72f),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                exact.ifBlank { nearest?.text.orEmpty() }.ifBlank {
                    stringResource(
                        when {
                            loading -> Res.string.cn_subtitle_scanning
                            cues?.isEmpty() == true -> Res.string.cn_subtitle_preview_unavailable
                            else -> Res.string.cn_subtitle_preview_empty
                        },
                    )
                },
                maxLines = 6,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SubtitleTextAction(
                    stringResource(if (followsSelection) Res.string.cn_subtitle_preview_lock else Res.string.cn_subtitle_preview_follow),
                    onClick = {
                    fixedKey = selected?.key
                    followsSelection = !followsSelection
                    },
                )
                SubtitleTextAction(stringResource(Res.string.compose_player_subtitles), onClick = { chooseTrack = true })
                SubtitleTextAction(stringResource(Res.string.action_done), onClick = { showSubtitlePreview = false })
            }
        }
    }
    if (chooseTrack) {
        CinemanaSubtitleTrackDialog(choices, choice?.key, { chooseTrack = false }) {
            fixedKey = it?.key
            followsSelection = false
            chooseTrack = false
        }
    }
}
