package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FontArea
import com.nuvio.app.core.ui.FontScaleRegion
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.features.details.MetaVideo
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.episode_no_search_results
import nuvio.composeapp.generated.resources.episode_search_number
import nuvio.composeapp.generated.resources.episode_show_all
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodeLookup(episodes: List<MetaVideo>, onEpisodeClick: (MetaVideo) -> Unit) {
    var opened by remember(episodes.firstOrNull()?.id) { mutableStateOf(false) }
    TextButton(onClick = { opened = true }) {
        Text(stringResource(Res.string.episode_show_all))
    }
    if (opened) {
        var query by remember { mutableStateOf("") }
        val results = remember(episodes, query) {
            val number = query.trim().toIntOrNull()
            if (query.isBlank()) episodes else episodes.filter { it.episode == number && number != null }
        }
        NuvioModalBottomSheet(
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            onDismissRequest = { opened = false },
        ) {
            FontScaleRegion(FontArea.EPISODES) {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NuvioInputField(
                        value = query,
                        onValueChange = { query = it.take(12) },
                        placeholder = stringResource(Res.string.episode_search_number),
                    )
                    if (results.isEmpty()) {
                        Text(stringResource(Res.string.episode_no_search_results), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                            itemsIndexed(results, key = { index, episode -> "${episode.id}:$index" }) { _, episode ->
                                TextButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        opened = false
                                        onEpisodeClick(episode)
                                    },
                                ) {
                                    Text(listOfNotNull(episode.episode?.toString(), episode.title).joinToString(" · "))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
