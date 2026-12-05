package com.nuvio.app.features.cinemana

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.MetaVideo
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaBatchSelectionDialog(
    episodes: List<MetaVideo>,
    onAdd: (Set<String>) -> Unit,
    onExclude: (Set<String>) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var rangeText by remember { mutableStateOf("") }
    var gridMode by remember { mutableStateOf<BatchGridSelection?>(null) }
    val mode = gridMode
    if (mode != null) {
        BatchEpisodeGrid(
            mode = mode,
            episodes = episodes,
            onApply = { ids ->
                if (mode == BatchGridSelection.Add) onAdd(ids) else onExclude(ids)
                onDismiss()
            },
            onDismiss = { gridMode = null },
        )
        return
    }

    val range = remember(rangeText) { cinemanaEpisodeRange(rangeText) }
    val rangeIds = remember(episodes, range) {
        episodes.filter { it.episode?.let { number -> range?.contains(number) } == true }.map(MetaVideo::id).toSet()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.cn_download_advanced)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NuvioInputField(
                    rangeText,
                    onValueChange = { rangeText = it.take(24) },
                    placeholder = stringResource(Res.string.cn_download_episode_range),
                )
                Row {
                    TextButton(enabled = rangeIds.isNotEmpty(), onClick = { onAdd(rangeIds); onDismiss() }) {
                        Text(stringResource(Res.string.cn_download_include_range))
                    }
                    TextButton(enabled = rangeIds.isNotEmpty(), onClick = { onExclude(rangeIds); onDismiss() }) {
                        Text(stringResource(Res.string.cn_download_exclude_range))
                    }
                }
                TextButton(onClick = { gridMode = BatchGridSelection.Add }) {
                    Text(stringResource(Res.string.cn_download_select_grid))
                }
                TextButton(onClick = { gridMode = BatchGridSelection.Exclude }) {
                    Text(stringResource(Res.string.cn_download_exclude_grid))
                }
                TextButton(onClick = { onClear(); onDismiss() }) {
                    Text(stringResource(Res.string.cn_download_clear_selection))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) } },
    )
}

private enum class BatchGridSelection { Add, Exclude }

@Composable
private fun BatchEpisodeGrid(
    mode: BatchGridSelection,
    episodes: List<MetaVideo>,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val groups = remember(episodes) { episodes.groupBy { it.season ?: 1 } }
    val episodeIds = remember(episodes) { episodes.map(MetaVideo::id).toSet() }
    val gridState = rememberLazyGridState()
    var marked by remember { mutableStateOf<Set<String>>(emptySet()) }
    val tokens = MaterialTheme.nuvio
    val heading = stringResource(
        if (mode == BatchGridSelection.Add) Res.string.cn_download_select_grid else Res.string.cn_download_exclude_grid,
    )
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.78f),
            shape = tokens.shapes.compactCard,
            color = tokens.colors.surfaceSheet,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(heading, style = MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.cn_download_grid_hint), style = MaterialTheme.typography.bodySmall)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(48.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f).pointerInput(episodeIds) {
                        var position = Offset.Zero
                        val touched = mutableSetOf<String>()
                        fun markAt(point: Offset) {
                            val cell = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
                                it.key in episodeIds &&
                                    point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                                    point.y >= it.offset.y && point.y < it.offset.y + it.size.height
                            }
                            val id = cell?.key as? String ?: return
                            if (touched.add(id)) marked = marked + id
                        }
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                position = it
                                touched.clear()
                                markAt(it)
                            },
                        ) { change, amount ->
                            change.consume()
                            position += amount
                            markAt(position)
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    groups.forEach { (season, group) ->
                        item(key = "season-$season", span = { GridItemSpan(maxLineSpan) }) { BatchSeasonStrip(season) }
                        items(group, key = MetaVideo::id) { episode ->
                            val selected = episode.id in marked
                            Surface(
                                onClick = { marked = if (selected) marked - episode.id else marked + episode.id },
                                modifier = Modifier.heightIn(min = 44.dp).semantics { this.selected = selected },
                                shape = tokens.shapes.compactCard,
                                color = if (selected) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
                                border = BorderStroke(1.dp, if (selected) tokens.colors.borderFocus else tokens.colors.borderDefault),
                            ) {
                                Text(
                                    episode.episode?.toString() ?: "–",
                                    Modifier.padding(vertical = 10.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
                Row {
                    TextButton(onClick = { onApply(marked) }, enabled = marked.isNotEmpty()) {
                        Text(stringResource(Res.string.action_done))
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
                }
            }
        }
    }
}
