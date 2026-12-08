package com.nuvio.app.features.downloads

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.*
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.cinemana.CinemanaBatchDownloads
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private data class DownloadRemoval(
    val ids: Set<String> = emptySet(),
    val groups: List<DownloadGroup> = emptyList(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadsLibraryPanel(
    onPlay: (DownloadItem) -> Unit,
    onDetails: (DownloadItem) -> Unit,
    scrollToTopRequests: Flow<Unit>,
    header: @Composable (String?, (() -> Unit)?, @Composable RowScope.() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = ProfileRepository.activeProfileId
    var settings by remember(profile) { mutableStateOf(DownloadsPresentation.load(profile)) }
    val state by remember { DownloadsRepository.ensureLoaded(); DownloadsRepository.uiState }.collectAsStateWithLifecycle()
    val batch by CinemanaBatchDownloads.progress.collectAsStateWithLifecycle()
    val items = remember(state.items, settings) { settings.ordered(state.items) }
    val groups = remember(state.items, settings) { settings.groups(state.items) }
    var groupId by rememberSaveable(profile) { mutableStateOf<String?>(null) }
    val currentGroup = groups.firstOrNull { it.id == groupId }
    val pager = rememberPagerState { 2 }
    val listState = rememberLazyListState()
    val openGroupState = key(groupId) { rememberLazyListState() }
    val groupGridState = rememberLazyGridState()
    val groupRowState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var deletion by remember { mutableStateOf<DownloadRemoval?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var groupChoice by remember { mutableStateOf(false) }
    var editGroup by remember { mutableStateOf<DownloadGroup?>(null) }
    var createGroup by remember { mutableStateOf(false) }
    val power = rememberCinemanaPowerAccess()
    ScreenActivityEffect(scrollToTopRequests, currentGroup?.id, pager.settledPage, settings.horizontalGroups) { active ->
        if (active) scrollToTopRequests.collect {
            when {
                currentGroup != null -> openGroupState.animateScrollToItem(0)
                pager.settledPage == 0 -> listState.animateScrollToItem(0)
                settings.horizontalGroups -> groupRowState.animateScrollToItem(0)
                else -> groupGridState.animateScrollToItem(0)
            }
        }
    }
    val clearSelection = { selecting = false; checked = emptyList() }
    val update: ((DownloadsPresentation) -> DownloadsPresentation) -> Unit = { change ->
        settings = change(settings)
        DownloadsPresentation.save(profile, settings)
    }
    val toggle: (String) -> Unit = { id -> checked = if (id in checked) checked - id else checked + id }
    val leaveGroup = { clearSelection(); groupId = null }
    PlatformBackHandler(LocalScreenActive.current && (selecting || currentGroup != null)) {
        if (selecting) clearSelection() else leaveGroup()
    }
    val onResume: (DownloadItem) -> Unit = { item ->
        val resume = { DownloadsRepository.resumeDownload(item.id) }
        if (item.isCinemanaTransfer && power != null) power(resume) else resume()
    }
    LaunchedEffect(state.completedItems.size) { DownloadsRepository.markCompletedSeen() }

    Column(modifier.fillMaxSize()) {
        header(currentGroup?.title, if (currentGroup != null) leaveGroup else null) {
            IconButton(onClick = { settingsOpen = true }) {
                Icon(Icons.Rounded.Settings, stringResource(Res.string.cn_download_settings),
                    tint = MaterialTheme.nuvio.colors.textPrimary)
            }
            IconButton(onClick = { if (selecting) clearSelection() else selecting = true }, enabled = !deleting) {
                Icon(Icons.Rounded.Delete, stringResource(Res.string.cn_download_select_delete),
                    tint = MaterialTheme.nuvio.colors.textPrimary)
            }
        }
        if (currentGroup == null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(Res.string.cn_download_items, Res.string.cn_download_groups).forEachIndexed { index, label ->
                    val selected = pager.currentPage == index
                    val colors = MaterialTheme.nuvio.colors
                    val color by animateColorAsState(if (selected) colors.overlaySelected else colors.surface)
                    Surface(
                        selected = selected,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        enabled = !selecting,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        color = color,
                        contentColor = if (selected) colors.textPrimary else colors.textMuted,
                    ) {
                        Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
        if (selecting) {
            val usingGroups = currentGroup == null && pager.settledPage == 1
            val available = if (usingGroups) groups.map(DownloadGroup::id) else (currentGroup?.items ?: items).map(DownloadItem::id)
            val chosen = checked.filter { it in available }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = clearSelection) { Text(stringResource(Res.string.action_cancel)) }
                TextButton(onClick = { checked = available }) { Text(stringResource(Res.string.cn_download_select_all)) }
                TextButton(
                    enabled = chosen.isNotEmpty() && !deleting,
                    onClick = {
                        if (usingGroups) groupChoice = true
                        else deletion = DownloadRemoval(ids = chosen.toSet())
                    },
                ) { Text(stringResource(Res.string.action_delete) + " (${chosen.size})") }
            }
        }

        val itemList: @Composable (List<DownloadItem>) -> Unit = { entries ->
            NuvioScreen(
                topPadding = 4.dp,
                horizontalPadding = 16.dp,
                listState = if (currentGroup == null) listState else openGroupState,
                itemSpacing = settings.itemSpacing.coerceIn(0, 40).dp,
            ) {
                if (currentGroup == null) {
                    batch?.let { progress ->
                        item(key = "batch-progress") {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(progress.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    when {
                                        progress.waitingToRetry -> stringResource(Res.string.cn_download_batch_waiting, progress.checked, progress.total)
                                        progress.isRunning -> stringResource(Res.string.cn_download_preparing, progress.checked, progress.total)
                                        else -> stringResource(Res.string.cn_download_batch_result, progress.queued, progress.existing, progress.failed.size)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (progress.isRunning && progress.total > 0) LinearProgressIndicator(
                                    progress = { progress.checked.toFloat() / progress.total },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                if (entries.isEmpty()) item { DownloadsEmpty(Res.string.downloads_empty_title) }
                items(entries, key = { it.id }) { item ->
                    DownloadLibraryItem(
                        item, settings, selecting, item.id in checked, settings.personalGroups,
                        onOpen = { if (selecting) toggle(item.id) else if (item.isPlayable) onPlay(item) else onDetails(item) },
                        onDetails = { onDetails(item) },
                        onPause = { DownloadsRepository.pauseDownload(item.id) },
                        onResume = { onResume(item) },
                        onDelete = { if (!deleting) deletion = DownloadRemoval(ids = setOf(item.id)) },
                        onMembership = { id, included -> update { it.setMembership(id, item.id, included) } },
                    )
                }
            }
        }
        if (currentGroup != null) {
            itemList(currentGroup.items)
        } else {
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), userScrollEnabled = !selecting) { page ->
                if (page == 0) itemList(items)
                else DownloadGroupsPage(
                    groups = groups, settings = settings, selecting = selecting, checked = checked,
                    gridState = groupGridState, rowState = groupRowState,
                    onCreate = { createGroup = true },
                    onOpen = { if (selecting) toggle(it.id) else groupId = it.id },
                    onEdit = { editGroup = it },
                    onRemove = { group, files ->
                        if (!deleting) deletion = DownloadRemoval(
                            ids = if (files) group.items.map(DownloadItem::id).toSet() else emptySet(),
                            groups = listOf(group),
                        )
                    },
                )
            }
        }
    }

    if (settingsOpen) DownloadPresentationSheet(settings, update, onDismiss = { settingsOpen = false })
    if (createGroup || editGroup != null) {
        DownloadGroupEditor(editGroup, onDismiss = { editGroup = null; createGroup = false }) { info ->
            val group = editGroup
            update { if (group == null) it.createGroup(info) else it.editGroup(group.id, info) }
            editGroup = null
            createGroup = false
        }
    }
    if (groupChoice) {
        val chosen = groups.filter { it.id in checked }
        NuvioModalBottomSheet(
            onDismissRequest = { groupChoice = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            listOf(false, true).forEach { files ->
                TextButton(onClick = {
                    groupChoice = false
                    deletion = DownloadRemoval(
                        ids = if (files) chosen.flatMap(DownloadGroup::items).map(DownloadItem::id).toSet() else emptySet(),
                        groups = chosen,
                    )
                }) {
                    Text(stringResource(if (files) Res.string.cn_download_group_delete_files else Res.string.cn_download_group_remove))
                }
            }
        }
    }
    val failureMessage = stringResource(Res.string.cn_download_delete_failed)
    deletion?.let { request ->
        NuvioStatusModal(
            title = stringResource(Res.string.action_delete_confirm_title),
            message = stringResource(if (request.ids.isEmpty()) Res.string.cn_download_group_remove_message else Res.string.cn_download_delete_files_message),
            isVisible = true,
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onDismiss = { deletion = null },
            onConfirm = {
                deletion = null
                deleting = true
                scope.launch {
                    val failures = withContext(NonCancellable) {
                        val failures = if (request.ids.isEmpty()) emptySet() else DownloadsRepository.deleteDownloads(request.ids)
                        val next = DownloadsPresentation.load(profile)
                            .forgetGroups(request.groups.filter { group -> group.items.none { it.id in failures } })
                            .removeItemReferences(request.ids - failures)
                        DownloadsPresentation.save(profile, next)
                        if (ProfileRepository.activeProfileId == profile) settings = next
                        failures
                    }
                    if (failures.isNotEmpty()) {
                        checked = if (request.groups.isEmpty()) failures.toList()
                            else request.groups.filter { group -> group.items.any { it.id in failures } }.map(DownloadGroup::id)
                        NuvioToastController.show(failureMessage)
                    } else clearSelection()
                    deleting = false
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadLibraryItem(
    item: DownloadItem,
    style: DownloadsPresentation,
    selecting: Boolean,
    checked: Boolean,
    personalGroups: List<PersonalDownloadGroup>,
    onOpen: () -> Unit,
    onDetails: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onMembership: (String, Boolean) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val tokens = MaterialTheme.nuvio
    val height = style.itemHeight.coerceIn(72, 240).dp
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = height)
            .combinedClickable(onClick = onOpen, onLongClick = if (selecting) null else ({ menu = true })),
        shape = RoundedCornerShape(8.dp),
        color = if (checked) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (style.showArtwork) {
                val art = item.poster ?: item.episodeThumbnail ?: item.background
                Box(
                    Modifier.width((height - 16.dp) * 0.68f).height(height - 16.dp).clip(RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (art != null) AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(Icons.Rounded.Folder, null, tint = tokens.colors.textMuted)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val title = item.displayTitle()
                Text(title, style = MaterialTheme.typography.titleSmall, color = tokens.colors.textPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (style.showEpisode) {
                    val subtitle = downloadDisplaySubtitle(item, title)
                    if (subtitle.isNotBlank()) Text(subtitle, color = tokens.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (style.showStatus || !item.isPlayable) Text(statusText(item), color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.status == DownloadStatus.Downloading && !item.cinemanaQueued) {
                    LinearProgressIndicator(progress = { item.progressFraction }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (selecting) Checkbox(checked, onCheckedChange = { onOpen() })
            else Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Rounded.MoreVert, stringResource(Res.string.cn_download_item_actions), tint = tokens.colors.textPrimary)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (item.isPlayable) DropdownMenuItem({ Text(stringResource(Res.string.action_play)) }, {
                        menu = false; onOpen()
                    })
                    DropdownMenuItem({ Text(stringResource(Res.string.cn_download_view_details)) }, { menu = false; onDetails() })
                    when (item.status) {
                        DownloadStatus.Downloading -> DropdownMenuItem({ Text(stringResource(Res.string.compose_action_pause)) }, {
                            menu = false; onPause()
                        })
                        DownloadStatus.Paused, DownloadStatus.Failed -> DropdownMenuItem({ Text(stringResource(Res.string.action_resume)) }, {
                            menu = false; onResume()
                        })
                        else -> Unit
                    }
                    personalGroups.forEach { group ->
                        val included = item.id in group.itemIds
                        DropdownMenuItem(
                            text = { Text(stringResource(
                                if (included) Res.string.cn_download_group_detach else Res.string.cn_download_group_attach,
                                group.info.name,
                            )) },
                            onClick = { menu = false; onMembership(group.id, !included) },
                        )
                    }
                    DropdownMenuItem({ Text(stringResource(Res.string.action_delete)) }, { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun DownloadGroupsPage(
    groups: List<DownloadGroup>,
    settings: DownloadsPresentation,
    selecting: Boolean,
    checked: List<String>,
    gridState: LazyGridState,
    rowState: LazyListState,
    onCreate: () -> Unit,
    onOpen: (DownloadGroup) -> Unit,
    onEdit: (DownloadGroup) -> Unit,
    onRemove: (DownloadGroup, Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = onCreate, enabled = !selecting, modifier = Modifier.padding(horizontal = 12.dp)) {
            Icon(Icons.Rounded.Add, null)
            Text(stringResource(Res.string.cn_download_group_create))
        }
        if (groups.isEmpty()) DownloadsEmpty(Res.string.cn_download_no_groups)
        val tile: @Composable (DownloadGroup) -> Unit = { group ->
            DownloadGroupTile(group, settings, selecting, group.id in checked, { onOpen(group) }, { onEdit(group) },
                { files -> onRemove(group, files) })
        }
        if (settings.horizontalGroups) {
            LazyRow(state = rowState, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(groups, key = DownloadGroup::id) { group ->
                    Box(Modifier.width(settings.groupArtSize.coerceIn(80, 240).dp)) { tile(group) }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(settings.groupColumns.coerceIn(1, 4)),
                state = gridState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = nuvioSafeBottomPadding(20.dp)),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { items(groups, key = DownloadGroup::id) { tile(it) } }
        }
    }
}

@Composable
private fun DownloadGroupTile(
    group: DownloadGroup,
    settings: DownloadsPresentation,
    selecting: Boolean,
    checked: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onRemove: (Boolean) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(8.dp),
        color = if (checked) tokens.colors.overlaySelected else tokens.colors.surfaceCard,
    ) {
        Column(Modifier.padding(6.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val size = minOf(maxWidth, settings.groupArtSize.coerceIn(80, 240).dp)
                Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                    if (settings.showGroupArtwork && group.artwork.isNotBlank()) {
                        AsyncImage(group.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else Icon(Icons.Rounded.Folder, null, Modifier.size(36.dp), tint = tokens.colors.textMuted)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(group.title, style = MaterialTheme.typography.titleSmall, color = tokens.colors.textPrimary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (settings.showGroupStats) Text(
                        stringResource(Res.string.cn_download_group_summary, group.completedCount, group.items.size, formatBytes(group.bytes)),
                        style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted,
                    )
                    if (group.info.note.isNotBlank()) Text(group.info.note, style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (selecting) Checkbox(checked, onCheckedChange = { onOpen() })
                else Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Rounded.MoreVert, stringResource(Res.string.cn_download_group_actions),
                            tint = tokens.colors.textPrimary)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(Res.string.action_edit)) }, { menu = false; onEdit() })
                        DropdownMenuItem({ Text(stringResource(Res.string.cn_download_group_remove)) }, { menu = false; onRemove(false) })
                        DropdownMenuItem({ Text(stringResource(Res.string.cn_download_group_delete_files)) }, { menu = false; onRemove(true) })
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsEmpty(message: org.jetbrains.compose.resources.StringResource) {
    Text(stringResource(message), modifier = Modifier.fillMaxWidth().padding(20.dp),
        color = MaterialTheme.nuvio.colors.textMuted)
}
