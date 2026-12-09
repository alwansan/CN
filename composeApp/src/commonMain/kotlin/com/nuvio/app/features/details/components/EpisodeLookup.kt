package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FontArea
import com.nuvio.app.core.ui.FontScaleRegion
import com.nuvio.app.core.ui.NuvioPrimaryButton
import androidx.compose.runtime.saveable.rememberSaveable
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioFastScrollbar
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.EpisodeRatingsVisibility
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.episode_no_search_results
import nuvio.composeapp.generated.resources.episode_search_number
import nuvio.composeapp.generated.resources.episode_show_all
import org.jetbrains.compose.resources.stringResource

internal const val EPISODE_PREVIEW_COUNT = 5

internal fun filterEpisodesByNumber(episodes: List<MetaVideo>, query: String): List<MetaVideo> {
    if (query.isBlank()) return episodes
    val number = query.trim().map { digit -> digit.digitToIntOrNull()?.digitToChar() ?: digit }
        .joinToString("").toIntOrNull() ?: return emptyList()
    return episodes.filter { it.episode == number }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodeLookup(
    meta: MetaDetails,
    episodes: List<MetaVideo>,
    progressByVideoId: Map<String, WatchProgressEntry>,
    watchedKeys: Set<String>,
    episodeRatings: Map<Pair<Int, Int>, Double>,
    episodeRatingsVisibility: EpisodeRatingsVisibility,
    blurUnwatchedEpisodes: Boolean,
    onEpisodeClick: ((MetaVideo) -> Unit)?,
    onEpisodeLongPress: ((MetaVideo) -> Unit)?,
    onEpisodeDownload: ((MetaVideo) -> Unit)?,
    onEpisodeArtworkClick: ((MetaVideo) -> Unit)? = null,
    selectedEpisodeId: String? = null,
    selectionMotionMillis: Int = 0,
    scrollbarOpacity: Int,
) {
    var opened by rememberSaveable(meta.id, episodes.firstOrNull()?.season) { mutableStateOf(false) }
    val title = stringResource(Res.string.episode_show_all)
    NuvioPrimaryButton(text = title, onClick = { opened = true })
    if (!opened) return

    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(episodes, query) { filterEpisodesByNumber(episodes, query) }
    val episodeList = rememberLazyListState()
    NuvioModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { opened = false },
    ) {
        FontScaleRegion(FontArea.EPISODES) {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it.filter(Char::isDigit).take(9)
                            episodeList.requestScrollToItem(0)
                        },
                        label = { Text(stringResource(Res.string.episode_search_number)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    LazyColumn(
                        state = episodeList,
                        modifier = Modifier.fillMaxWidth().absolutePadding(left = 16.dp, right = 24.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (results.isEmpty()) {
                            item(key = "empty") {
                                Text(
                                    stringResource(Res.string.episode_no_search_results),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        itemsIndexed(results, key = { index, episode -> "${episode.id}:$index" }) { _, episode ->
                            DetailSeriesListEpisode(
                                meta = meta,
                                episode = episode,
                                progressByVideoId = progressByVideoId,
                                watchedKeys = watchedKeys,
                                episodeRatings = episodeRatings,
                                episodeRatingsVisibility = episodeRatingsVisibility,
                                blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                                onEpisodeClick = onEpisodeClick?.let { click -> { opened = false; click(it) } },
                                onEpisodeArtworkClick = onEpisodeArtworkClick?.let { click -> { opened = false; click(it) } },
                                selected = selectedEpisodeId == episode.id,
                                selectionMotionMillis = selectionMotionMillis,
                                onEpisodeLongPress = onEpisodeLongPress?.let { longPress -> { opened = false; longPress(it) } },
                                onEpisodeDownload = onEpisodeDownload?.let { download -> { opened = false; download(it) } },
                            )
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        NuvioFastScrollbar(episodeList, Modifier.align(AbsoluteAlignment.CenterRight), scrollbarOpacity)
                    }
                }
            }
        }
    }
}
