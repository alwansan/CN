package com.nuvio.app.features.cinemana

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemanaSingleDownloadSheet(
    meta: MetaDetails,
    episode: MetaVideo?,
    requestAccess: (() -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val profile = ProfileRepository.activeProfileId
    var attempt by remember { mutableIntStateOf(0) }
    var streams by remember { mutableStateOf<List<StreamItem>?>(null) }
    var chosen by remember { mutableStateOf<StreamItem?>(null) }
    val failed = stringResource(Res.string.download_failed)
    LaunchedEffect(meta.id, episode?.id, attempt) {
        streams = null
        chosen = null
        val options = cinemanaDownloadStreams(meta, episode)
        streams = options
        chosen = options.firstOrNull()
    }

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .padding(bottom = nuvioSafeBottomPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val label = episode?.let { localizedEpisodeTitle(it.title, it.episode) ?: it.title } ?: meta.name
            Text(label, style = MaterialTheme.typography.titleLarge)
            val options = streams
            when {
                options == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                options.isEmpty() -> {
                    Text(stringResource(Res.string.cn_download_no_qualities))
                    TextButton(onClick = { attempt++ }) { Text(stringResource(Res.string.action_retry)) }
                }
                else -> {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(options, key = { checkNotNull(it.cinemanaVariantKey) }) { option ->
                            NuvioBottomSheetActionRow(
                                title = option.streamSubtitle ?: option.streamLabel,
                                selected = option == chosen,
                                onClick = { chosen = option },
                            )
                        }
                    }
                    Text(stringResource(Res.string.cn_download_access_hint), style = MaterialTheme.typography.bodySmall)
                    NuvioPrimaryButton(
                        text = stringResource(Res.string.cn_download_start),
                        enabled = chosen != null,
                        onClick = {
                            val stream = chosen ?: return@NuvioPrimaryButton
                            requestAccess {
                                if (profile == ProfileRepository.activeProfileId) {
                                    val result = runCatching { enqueueCinemana(meta, episode, stream) }.getOrNull()
                                    NuvioToastController.show(result?.toastMessage() ?: failed)
                                    if (result == DownloadEnqueueResult.Started || result == DownloadEnqueueResult.AlreadySaved ||
                                        result == DownloadEnqueueResult.Replaced
                                    ) onDismiss()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemanaBatchDownloadSheet(
    meta: MetaDetails,
    episodes: List<MetaVideo>,
    requestAccess: (() -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val profile = ProfileRepository.activeProfileId
    val batch by CinemanaBatchDownloads.progress.collectAsStateWithLifecycle()
    val current = batch?.takeIf { it.metaId == meta.id && it.profile == profile }
    val busy = batch?.isRunning == true
    val seasons = remember(episodes) { episodes.map { it.season ?: 1 }.distinct() }
    var season by remember { mutableStateOf<Int?>(null) }
    var preferredQuality by remember { mutableStateOf<Int?>(null) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var overrides by remember { mutableStateOf<Map<String, Int?>>(emptyMap()) }
    var rangeText by remember { mutableStateOf("") }
    val visible = remember(episodes, season) { episodes.filter { season == null || (it.season ?: 1) == season } }
    val visibleIds = remember(visible) { visible.map(MetaVideo::id).toSet() }
    val range = remember(rangeText) { cinemanaEpisodeRange(rangeText) }
    fun qualityFor(id: String): Int? = if (id in overrides) overrides[id] else preferredQuality
    fun submit(choices: List<CinemanaBatchChoice>) {
        requestAccess { CinemanaBatchDownloads.start(meta, profile, choices) }
    }

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = nuvioSafeBottomPadding(14.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(Res.string.cn_download_batch), style = MaterialTheme.typography.titleLarge)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "seasons") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = season == null,
                            enabled = !busy,
                            onClick = { season = null },
                            label = { Text(stringResource(Res.string.cn_download_all_seasons)) },
                        )
                        seasons.forEach { number ->
                            FilterChip(
                                selected = season == number,
                                enabled = !busy,
                                onClick = { season = number },
                                label = { Text(stringResource(Res.string.cn_download_season, number)) },
                            )
                        }
                    }
                }
                item(key = "quality") {
                    Text(stringResource(Res.string.cn_download_quality_hint), style = MaterialTheme.typography.bodySmall)
                    CinemanaQualityMenu(preferredQuality, enabled = !busy, onSelect = { preferredQuality = it })
                }
                item(key = "selection") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { selection = selection + visibleIds }, enabled = !busy) {
                            Text(stringResource(Res.string.cn_download_select_shown))
                        }
                        TextButton(onClick = { selection = emptySet() }, enabled = !busy && selection.isNotEmpty()) {
                            Text(stringResource(Res.string.cn_download_clear_selection))
                        }
                    }
                    if (!busy) {
                        NuvioInputField(
                            value = rangeText,
                            onValueChange = { rangeText = it.take(24) },
                            placeholder = stringResource(Res.string.cn_download_episode_range),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(
                                enabled = range != null,
                                onClick = { selection = selection + visible.filter { it.episode?.let { number -> range?.contains(number) } == true }.map(MetaVideo::id) },
                            ) { Text(stringResource(Res.string.cn_download_include_range)) }
                            TextButton(
                                enabled = range != null,
                                onClick = { selection = selection - visible.filter { it.episode?.let { number -> range?.contains(number) } == true }.map(MetaVideo::id).toSet() },
                            ) { Text(stringResource(Res.string.cn_download_exclude_range)) }
                        }
                    }
                }
                items(visible, key = { it.id }) { episode ->
                    val checked = episode.id in selection
                    val episodeTitle = localizedEpisodeTitle(episode.title, episode.episode) ?: episode.title
                    val code = localizedSeasonEpisodeCode(episode.season, episode.episode)
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = checked,
                            enabled = !busy,
                            role = Role.Checkbox,
                            onValueChange = { selection = if (it) selection + episode.id else selection - episode.id },
                        ).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                        Text(listOfNotNull(code, episodeTitle).joinToString(" · "), modifier = Modifier.weight(1f))
                        if (checked) {
                            CinemanaQualityMenu(
                                value = qualityFor(episode.id),
                                enabled = !busy,
                                onSelect = { overrides = overrides + (episode.id to it) },
                            )
                        }
                    }
                }
            }
            if (current != null) {
                val summary = if (current.isRunning) {
                    stringResource(Res.string.cn_download_preparing, current.checked, current.total)
                } else {
                    stringResource(Res.string.cn_download_batch_result, current.queued, current.existing, current.failed.size)
                }
                Text(summary, style = MaterialTheme.typography.bodySmall)
                if (!current.isRunning && current.failed.isNotEmpty()) {
                    TextButton(onClick = { submit(current.failed) }) {
                        Text(stringResource(Res.string.cn_download_retry_failed))
                    }
                }
            } else if (busy) {
                Text(stringResource(Res.string.cn_download_batch_busy), style = MaterialTheme.typography.bodySmall)
            }
            if (!busy) {
                Text(stringResource(Res.string.cn_download_access_hint), style = MaterialTheme.typography.bodySmall)
            }
            NuvioPrimaryButton(
                text = stringResource(Res.string.cn_download_start_count, selection.size),
                enabled = !busy && selection.isNotEmpty(),
                onClick = {
                    submit(episodes.filter { it.id in selection }.map {
                        CinemanaBatchChoice(it, qualityFor(it.id))
                    })
                },
            )
        }
    }
}

private val qualityHeights = listOf(2160, 1440, 1080, 720, 480, 360, 240, 144)

@Composable
private fun CinemanaQualityMenu(value: Int?, enabled: Boolean, onSelect: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val best = stringResource(Res.string.cn_download_best_quality)
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) {
            Text(value?.let { "${it}p" } ?: best)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(best) }, onClick = { open = false; onSelect(null) })
            qualityHeights.forEach { height ->
                DropdownMenuItem(
                    text = { Text("${height}p") },
                    onClick = { open = false; onSelect(height) },
                )
            }
        }
    }
}

internal fun cinemanaEpisodeRange(value: String): IntRange? {
    val normalized = value.map { digit -> digit.digitToIntOrNull()?.digitToChar() ?: digit }.joinToString("")
    val parts = normalized.split('-', '–', '—')
    if (parts.size !in 1..2) return null
    val start = parts.first().trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val end = parts.last().trim().toIntOrNull()?.takeIf { it >= start } ?: return null
    return start..end
}
