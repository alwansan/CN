package com.nuvio.app.features.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.localaccount.AccountList
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal val LibraryViewMode.titleRes get() = when (this) {
    LibraryViewMode.Downloads -> Res.string.compose_settings_root_downloads_title
    LibraryViewMode.Saved -> Res.string.library_source_saved
    LibraryViewMode.Cloud -> Res.string.library_source_cloud
    LibraryViewMode.Servers -> Res.string.library_source_servers
    LibraryViewMode.Notifications -> Res.string.cn_account_notifications
    LibraryViewMode.Subscriptions -> Res.string.cn_account_subscriptions
    LibraryViewMode.Favorites -> Res.string.cn_account_favorites
    LibraryViewMode.Later -> Res.string.cn_account_later
    LibraryViewMode.Watched -> Res.string.cn_account_watched
}

internal val LibraryViewMode.accountList get() = when (this) {
    LibraryViewMode.Notifications -> AccountList.Notifications
    LibraryViewMode.Subscriptions -> AccountList.Subscriptions
    LibraryViewMode.Favorites -> AccountList.Favorites
    LibraryViewMode.Later -> AccountList.Later
    LibraryViewMode.Watched -> AccountList.Watched
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryTabsSettings(settings: LibraryDisplaySettingsUiState, close: () -> Unit) {
    var reorder by rememberSaveable { mutableStateOf(false) }
    NuvioModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        AnimatedContent(reorder, label = "librarySettings") { editing ->
            if (editing) {
                LibraryTabOrder(settings.tabOrder, onBack = { reorder = false })
            } else {
                val optionalTabs = settings.tabOrder.filterNot { it == LibraryViewMode.Downloads }
                LazyColumn(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        NuvioScreenHeader(
                            title = stringResource(Res.string.cn_library_settings), includeStatusBarPadding = false,
                        )
                    }
                    item {
                        SettingsSection(title = stringResource(Res.string.cn_library_tabs), isTablet = false) {
                            SettingsGroup(isTablet = false) {
                                SettingsNavigationRow(
                                    title = stringResource(Res.string.cn_library_tab_order),
                                    description = stringResource(Res.string.cn_library_tab_order_hint),
                                    isTablet = false,
                                    onClick = { reorder = true },
                                )
                            }
                        }
                    }
                    item {
                        SettingsGroup(isTablet = false) {
                            optionalTabs.forEachIndexed { index, tab ->
                                if (index > 0) SettingsGroupDivider(isTablet = false)
                                SettingsSwitchRow(
                                    title = stringResource(tab.titleRes),
                                    checked = tab !in settings.hiddenTabs,
                                    isTablet = false,
                                    onCheckedChange = { LibraryDisplaySettingsRepository.setTabVisible(tab, it) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTabOrder(order: List<LibraryViewMode>, onBack: () -> Unit) {
    val listState = rememberLazyListState()
    val currentOrder by rememberUpdatedState(order)
    fun move(from: LibraryViewMode, to: LibraryViewMode) {
        val tabs = currentOrder
        LibraryDisplaySettingsRepository.setTabOrder(tabs.toMutableList().apply {
            remove(from)
            add(tabs.indexOf(to), from)
        })
    }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        move(LibraryViewMode.valueOf(from.key.toString()), LibraryViewMode.valueOf(to.key.toString()))
    }
    val earlier = stringResource(Res.string.cn_control_move_earlier)
    val later = stringResource(Res.string.cn_control_move_later)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        NuvioScreenHeader(
            title = stringResource(Res.string.cn_library_tab_order), onBack = onBack, includeStatusBarPadding = false,
        )
        LazyColumn(state = listState) {
            items(order, key = { it.name }) { tab ->
                ReorderableItem(reorderState, key = tab.name) { dragging ->
                    val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "libraryTabDrag")
                    val index = order.indexOf(tab)
                    Surface(
                        shadowElevation = elevation,
                        color = MaterialTheme.nuvio.colors.surfaceCard,
                        contentColor = MaterialTheme.nuvio.colors.textPrimary,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics {
                                customActions = buildList {
                                    order.getOrNull(index - 1)?.let {
                                        add(CustomAccessibilityAction(earlier) { move(tab, it); true })
                                    }
                                    order.getOrNull(index + 1)?.let {
                                        add(CustomAccessibilityAction(later) { move(tab, it); true })
                                    }
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.DragHandle, null, Modifier.size(44.dp).draggableHandle())
                            Text(stringResource(tab.titleRes), Modifier.weight(1f))
                            IconButton(enabled = index > 0, onClick = { move(tab, order[index - 1]) }) {
                                Icon(Icons.Rounded.ArrowUpward, earlier)
                            }
                        }
                    }
                }
            }
        }
    }
}
