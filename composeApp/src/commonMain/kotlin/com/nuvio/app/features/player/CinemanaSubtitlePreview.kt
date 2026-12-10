package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal interface EmbeddedSubtitlePreviewReader {
    suspend fun read(url: String, headers: Map<String, String>, index: Int): List<SubtitleSyncCue>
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
    var cues by remember(activeSourceUrl, choice?.key) { mutableStateOf<List<SubtitleSyncCue>?>(null) }
    var loading by remember(activeSourceUrl, choice?.key) { mutableStateOf(false) }
    LaunchedEffect(activePlaybackKey, choice?.key, external?.url) {
        if (choice == null) return@LaunchedEffect
        loading = true
        try {
            cues = if (external != null) {
                val url = external.url
                val headers = externalSubtitles.firstOrNull { it.url == url }?.headers.orEmpty()
                val body = if (url.startsWith("file:") || url.startsWith("content:")) {
                    files?.readLocalSubtitle(url)
                } else {
                    httpGetTextWithHeaders(url = url, headers = headers)
                }
                withContext(Dispatchers.Default) {
                    body?.let { PlayerSubtitleCueParser.parse(it, url) }.orEmpty()
                }
            } else {
                embeddedReader?.read(activeSourceUrl, activeSourceHeaders, embedded!!.index).orEmpty()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            cues = emptyList()
        } finally {
            loading = false
        }
    }
    val timingOffset = if (choice?.external?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true) {
        followedSubtitleDelayMs + subtitleDelayMs
    } else subtitleDelayMs
    val position = playbackSnapshot.positionMs - timingOffset
    val liveText = if (choice?.key == selected?.key && embedded != null) playerController?.currentSubtitleText().orEmpty() else ""
    val preview = liveText.ifBlank {
        cues.orEmpty().asSequence()
            .filter { position >= it.startTimeMs && position < it.endTimeMs }
            .map { it.text }.distinct().joinToString("\n")
    }
    Box(Modifier.fillMaxSize().padding(top = 72.dp, start = 14.dp, end = 14.dp)) {
        Column(
            modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 440.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text("${choice?.name ?: stringResource(Res.string.cn_subtitle_none)} · ${formatPlaybackTime(playbackSnapshot.positionMs)}", color = Color.White)
            Text(
                preview.ifBlank {
                    stringResource(
                        when {
                            loading -> Res.string.cn_subtitle_scanning
                            cues?.isEmpty() == true && embedded != null -> Res.string.cn_subtitle_preview_unavailable
                            else -> Res.string.cn_subtitle_preview_empty
                        },
                    )
                },
                maxLines = 6,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
