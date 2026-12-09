package com.nuvio.app.features.cinemana

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.updater.formatFileSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal data class CinemanaBatchSizeRequest(
    val choices: List<CinemanaBatchChoice>,
    val knownStreams: Map<String, List<StreamItem>>,
    val knownSizes: Map<Pair<String, String>, Long?>,
)

private data class SizeEstimate(val checked: Int = 0, val known: Int = 0, val bytes: Long = 0)

@Composable
internal fun CinemanaBatchSizeDialog(
    meta: MetaDetails,
    request: CinemanaBatchSizeRequest,
    onSize: (Pair<String, String>, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var estimate by remember(request) { mutableStateOf(SizeEstimate()) }
    val count = request.choices.size
    LaunchedEffect(meta.id, request) {
        for (wave in request.choices.chunked(CINEMANA_METADATA_WAVE)) {
            val variants = wave.mapNotNull { choice ->
                val id = choice.episode.id
                request.knownStreams[id]?.takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap(mutableMapOf())
            val missing = wave.map(CinemanaBatchChoice::episode).filter { it.id !in variants }
            if (missing.isNotEmpty()) {
                try {
                    resolveCinemanaDownloadWave(meta, missing, includeSubtitles = false) { episode, streams, status ->
                        if (status == 200) variants[episode.id] = streams
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                }
            }
            for (chunk in wave.chunked(4)) {
                coroutineScope {
                    chunk.map { choice ->
                        async {
                            val id = choice.episode.id
                            val stream = choice.selectStream(variants[id].orEmpty())
                            val key = stream?.cinemanaVariantKey?.let { id to it }
                            val bytes = if (stream != null && key != null) {
                                request.knownSizes[key] ?: cinemanaDownloadSize(stream)
                            } else null
                            if (key != null && bytes != null) onSize(key, bytes)
                            val previous = estimate
                            estimate = if (bytes == null) previous.copy(checked = previous.checked + 1)
                            else SizeEstimate(previous.checked + 1, previous.known + 1, previous.bytes + bytes)
                        }
                    }.awaitAll()
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.cn_download_calculate_size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (estimate.checked < count) {
                    Text(stringResource(Res.string.cn_download_calculating_size, estimate.checked, count))
                    LinearProgressIndicator(
                        progress = { estimate.checked.toFloat() / count.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (estimate.known > 0) Text(stringResource(
                    Res.string.cn_download_size_summary, formatFileSize(estimate.bytes), estimate.known, count,
                ))
                if (estimate.checked == count && estimate.known < count) {
                    Text(stringResource(Res.string.cn_download_size_unknown, count - estimate.known))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) } },
    )
}
