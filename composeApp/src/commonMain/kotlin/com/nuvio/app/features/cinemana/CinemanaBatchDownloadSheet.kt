package com.nuvio.app.features.cinemana

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioFastScrollbar
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.filterEpisodesByNumber
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.updater.formatFileSize
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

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
    var submitting by remember { mutableStateOf(false) }
    var submittedBatchId by rememberSaveable(profile, meta.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val busy = submitting || batch?.isRunning == true
    val submissionFailed = stringResource(Res.string.cn_download_batch_save_failed)
    LaunchedEffect(current, submittedBatchId) {
        if (current != null && current.id == submittedBatchId && !current.isRunning) onDismiss()
    }
    val seasonGroups = remember(episodes) { episodes.groupBy { it.season ?: 1 } }
    var season by remember { mutableStateOf<Int?>(null) }
    var episodeQuery by remember { mutableStateOf("") }
    var preferredQuality by remember { mutableStateOf<Int?>(null) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var overrides by remember { mutableStateOf<Map<String, Int?>>(emptyMap()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var sizeRequest by remember(meta.id) { mutableStateOf<CinemanaBatchSizeRequest?>(null) }
    val calculatingSize = sizeRequest != null
    var retryQualities by remember { mutableIntStateOf(0) }
    val episodeList = rememberLazyListState()
    val inSeason = season?.let { seasonGroups[it].orEmpty() } ?: episodes
    val visible = remember(inSeason, episodeQuery) { filterEpisodesByNumber(inSeason, episodeQuery) }
    val displayedGroups = remember(visible) { visible.groupBy { it.season ?: 1 } }
    val selectedEpisodes = remember(episodes, selection) { episodes.filter { it.id in selection } }
    val inspected = remember(episodes, inSeason, visible) {
        (visible + inSeason + episodes).distinctBy(MetaVideo::id)
    }
    val streams = remember(meta.id) { mutableStateMapOf<String, List<StreamItem>>() }
    val inspecting = remember(meta.id) { mutableStateMapOf<String, Boolean>() }
    val requestedEpisodes by rememberUpdatedState(selectedEpisodes)
    val episodesById = remember(episodes) { episodes.associateBy(MetaVideo::id) }
    val sizes = remember(meta.id) { mutableStateMapOf<Pair<String, String>, Long?>() }
    val best = stringResource(Res.string.cn_download_best_quality)
    val original = stringResource(Res.string.cn_download_original_quality)
    val qualityScope = remember(inSeason, selectedEpisodes) { (inSeason + selectedEpisodes).distinctBy(MetaVideo::id) }
    val qualityHeights = cinemanaQualityHeights(qualityScope.asSequence().flatMap { streams[it.id].orEmpty().asSequence() })
    val inspectedCount = qualityScope.count { it.id in streams }
    val hasFailedLookups = qualityScope.any { streams[it.id]?.isEmpty() == true }

    fun choice(episode: MetaVideo): CinemanaBatchChoice {
        val overridden = episode.id in overrides
        val height = if (overridden) overrides[episode.id] else preferredQuality
        return CinemanaBatchChoice(episode, height, exactHeight = overridden && height != null)
    }

    fun submit(choices: List<CinemanaBatchChoice>) {
        requestAccess {
            if (!submitting) {
                submitting = true
                scope.launch {
                    try {
                        submittedBatchId = CinemanaBatchDownloads.start(meta, profile, choices)
                        if (submittedBatchId == null) NuvioToastController.show(submissionFailed)
                    } finally {
                        submitting = false
                    }
                }
            }
        }
    }

    LaunchedEffect(season, episodeQuery) { episodeList.scrollToItem(0) }
    LaunchedEffect(meta.id, inspected, retryQualities, busy, calculatingSize) {
        if (busy || calculatingSize) return@LaunchedEffect
        while (true) {
            val wave = snapshotFlow {
                val visibleRows = episodeList.layoutInfo.visibleItemsInfo.asSequence()
                    .mapNotNull { (it.key as? String)?.let(episodesById::get) }
                (visibleRows + requestedEpisodes.asSequence() + inspected.asSequence())
                    .distinctBy(MetaVideo::id)
                    .filter { it.id !in streams }
                    .take(CINEMANA_METADATA_WAVE).toList()
            }.filter { it.isNotEmpty() }.first()
            wave.forEach { inspecting[it.id] = true }
            var rateLimited = false
            try {
                resolveCinemanaDownloadWave(meta, wave, includeSubtitles = false) { episode, variants, status ->
                    if (status == 429) rateLimited = true
                    else streams[episode.id] = variants
                    inspecting.remove(episode.id)
                }
                if (rateLimited) delay(20_000)
                else wave.forEach { if (it.id !in streams) streams[it.id] = emptyList() }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                wave.forEach { if (it.id !in streams) streams[it.id] = emptyList() }
            } finally {
                wave.forEach { inspecting.remove(it.id) }
            }
        }
    }

    val sizeWork = remember(meta.id) { mutableStateMapOf<Pair<String, String>, Boolean>() }
    LaunchedEffect(meta.id, visible, overrides, preferredQuality, busy, calculatingSize) {
        if (busy || calculatingSize) return@LaunchedEffect
        coroutineScope {
            repeat(2) {
                launch {
                    while (true) {
                        val work = snapshotFlow {
                            val visibleIds = episodeList.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
                            val visibleRows = visible.filter { it.id in visibleIds }
                            visibleRows.firstNotNullOfOrNull { episode ->
                                val stream = choice(episode).selectStream(streams[episode.id].orEmpty())
                                val variant = stream?.cinemanaVariantKey
                                val key = variant?.let { episode.id to it }
                                if (stream != null && key != null && key !in sizes && key !in sizeWork) key to stream else null
                            }
                        }.filterNotNull().first()
                        val (key, stream) = work
                        // A second worker may have taken this item while the flow resumed.
                        if (key in sizeWork || key in sizes) continue
                        sizeWork[key] = true
                        try {
                            sizes[key] = cinemanaDownloadSize(stream)
                        } finally {
                            sizeWork.remove(key)
                        }
                    }
                }
            }
        }
    }

    fun sizeFor(episode: MetaVideo, stream: StreamItem?): Long? =
        stream?.cinemanaVariantKey?.let { sizes[episode.id to it] }

    val selectedSizes = selectedEpisodes.mapNotNull { episode ->
        sizeFor(episode, choice(episode).selectStream(streams[episode.id].orEmpty()))
    }

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.fillMaxHeight(),
        fullHeight = true,
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            val controlsMaxHeight = maxHeight * 0.56f
            Column(
                Modifier.fillMaxHeight().padding(bottom = nuvioSafeBottomPadding(10.dp)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = controlsMaxHeight).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(Res.string.cn_download_batch),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        TextButton(
                            enabled = !busy && selectedEpisodes.size >= 2,
                            onClick = {
                                sizeRequest = CinemanaBatchSizeRequest(selectedEpisodes.map(::choice), streams.toMap(), sizes.toMap())
                            },
                        ) { Text(stringResource(Res.string.cn_download_calculate_size)) }
                        TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) }
                    }
                    NuvioInputField(
                        value = episodeQuery,
                        onValueChange = { episodeQuery = it.take(12) },
                        placeholder = stringResource(Res.string.episode_search_number),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val allSeasons = stringResource(Res.string.cn_download_all_seasons)
                        val seasonLabel = season?.let { stringResource(Res.string.cn_download_season, it) } ?: allSeasons
                        val seasons = listOf(allSeasons to null) +
                            seasonGroups.keys.map { stringResource(Res.string.cn_download_season, it) to it }
                        BatchChoiceMenu(seasonLabel, seasons, { season = it }, Modifier.weight(1f))
                        val quality = preferredQuality?.let { "${it}p" } ?: best
                        BatchChoiceMenu(
                            stringResource(Res.string.cn_download_quality_format, quality),
                            listOf(best to null) + qualityHeights.map { "${it}p" to it },
                            { preferredQuality = it },
                            Modifier.weight(1f),
                            enabled = !busy,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val allVisibleSelected = visible.isNotEmpty() && visible.all { it.id in selection }
                        OutlinedButton(
                            onClick = {
                                val ids = visible.map(MetaVideo::id)
                                selection = if (allVisibleSelected) selection - ids.toSet() else selection + ids
                            },
                            enabled = !busy && visible.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                        ) {
                            BatchButtonLabel(stringResource(
                                if (allVisibleSelected) Res.string.cn_download_unselect_shown else Res.string.cn_download_select_shown,
                            ))
                        }
                        OutlinedButton(
                            onClick = { showAdvanced = true },
                            enabled = !busy && inSeason.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                        ) { BatchButtonLabel(stringResource(Res.string.cn_download_advanced)) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(Res.string.cn_download_quality_progress, inspectedCount, qualityScope.size, visible.size),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (hasFailedLookups && !busy) {
                            TextButton(onClick = {
                                streams.filterValues { it.isEmpty() }.keys.forEach { streams.remove(it) }
                                retryQualities++
                            }) { Text(stringResource(Res.string.action_retry)) }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(end = 24.dp),
                        state = episodeList,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (visible.isEmpty()) {
                            item { Text(stringResource(Res.string.episode_no_search_results), style = MaterialTheme.typography.bodyMedium) }
                        }
                        displayedGroups.forEach { (number, group) ->
                            item(key = "season-$number") { BatchSeasonStrip(number) }
                            items(group, key = MetaVideo::id) { episode ->
                                val choices = streams[episode.id]
                                val effective = choice(episode).selectStream(choices.orEmpty())
                                BatchEpisodeCard(
                                    episode = episode,
                                    seriesTitle = meta.name,
                                    checked = episode.id in selection,
                                    enabled = !busy,
                                    choices = choices,
                                    quality = effective?.let { it.cinemanaHeight?.let { height -> "${height}p" } ?: original },
                                    size = sizeFor(episode, effective),
                                    onChecked = { checked ->
                                        selection = if (checked) selection + episode.id else selection - episode.id
                                    },
                                    onQuality = { overrides = overrides + (episode.id to it) },
                                    onUseBatchQuality = { overrides = overrides - episode.id },
                                )
                            }
                        }
                    }
                    NuvioFastScrollbar(episodeList, Modifier.align(Alignment.CenterEnd))
                }

                if (current != null) {
                    val summary = if (current.waitingToRetry) {
                        stringResource(Res.string.cn_download_batch_waiting, current.checked, current.total)
                    } else if (current.isRunning) {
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
                if (selectedSizes.isNotEmpty()) {
                    Text(
                        stringResource(
                            Res.string.cn_download_size_summary,
                            formatFileSize(selectedSizes.sum()),
                            selectedSizes.size,
                            selectedEpisodes.size,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                NuvioPrimaryButton(
                    text = stringResource(Res.string.cn_download_background_count, selectedEpisodes.size),
                    enabled = !busy && selectedEpisodes.isNotEmpty(),
                    onClick = { submit(selectedEpisodes.map(::choice)) },
                )
            }
        }
    }
    sizeRequest?.let { request ->
        CinemanaBatchSizeDialog(meta, request, onSize = { key, bytes -> sizes[key] = bytes }) { sizeRequest = null }
    }
    if (showAdvanced && !busy) {
        CinemanaBatchSelectionDialog(
            episodes = inSeason,
            onAdd = { selection = selection + it },
            onExclude = { selection = selection - it },
            onClear = { selection = emptySet() },
            onDismiss = { showAdvanced = false },
        )
    }
}

@Composable
internal fun BatchSeasonStrip(season: Int) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = tokens.shapes.compactCard,
        color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderDefault),
    ) {
        Text(
            stringResource(Res.string.cn_download_season, season),
            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            color = tokens.colors.textMuted,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun BatchEpisodeCard(
    episode: MetaVideo,
    seriesTitle: String,
    checked: Boolean,
    enabled: Boolean,
    choices: List<StreamItem>?,
    quality: String?,
    size: Long?,
    onChecked: (Boolean) -> Unit,
    onQuality: (Int?) -> Unit,
    onUseBatchQuality: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = tokens.shapes.compactCard,
        border = BorderStroke(1.dp, if (checked) tokens.colors.borderFocus else tokens.colors.borderDefault),
        color = if (checked) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChecked)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    episode.cinemanaDownloadCode() ?: stringResource(Res.string.cn_download_episode),
                    style = MaterialTheme.typography.titleMedium,
                )
                val title = localizedEpisodeTitle(episode.title, episode.episode) ?: episode.title
                if (title.isNotBlank() && !title.equals(seriesTitle, ignoreCase = true)) {
                    Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (size != null) Text(formatFileSize(size), style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted)
            }
            val heights = remember(choices) { cinemanaQualityHeights(choices.orEmpty().asSequence()) }
            val label = quality ?: stringResource(
                if (choices == null) Res.string.cn_download_quality_pending else Res.string.cn_download_quality_missing,
            )
            BatchChoiceMenu(
                title = label,
                choices = listOf(stringResource(Res.string.cn_download_best_quality) to null) + heights.map { "${it}p" to it },
                onSelect = onQuality,
                enabled = enabled && !choices.isNullOrEmpty(),
                modifier = Modifier.widthIn(max = 128.dp),
                onUseBatchQuality = onUseBatchQuality,
            )
        }
    }
}

@Composable
private fun BatchChoiceMenu(
    title: String,
    choices: List<Pair<String, Int?>>,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onUseBatchQuality: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            BatchButtonLabel(title)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onUseBatchQuality != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.cn_download_use_batch_quality)) },
                    onClick = { open = false; onUseBatchQuality() },
                )
            }
            choices.forEach { (label, value) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onSelect(value) })
            }
        }
    }
}

@Composable
private fun BatchButtonLabel(title: String) {
    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
}

private val episodeRangePattern = Regex("""^\s*([0-9]+)(?:(?:\s*[-–—]\s*|\s+)([0-9]+))?\s*$""")

internal fun cinemanaEpisodeRange(value: String): IntRange? {
    val normalized = value.map { digit -> digit.digitToIntOrNull()?.digitToChar() ?: digit }.joinToString("")
    val match = episodeRangePattern.matchEntire(normalized) ?: return null
    val start = match.groupValues[1].toIntOrNull() ?: return null
    val end = match.groups[2]?.value?.let { it.toIntOrNull() ?: return null } ?: start
    return (start..end).takeUnless { it.isEmpty() }
}
