package com.nuvio.app.features.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.components.ContinueWatchingWideCard
import com.nuvio.app.features.home.components.rememberContinueWatchingLayout
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesUiState
import com.nuvio.app.features.watchprogress.continueWatchingItemKey
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ContinueWatchingListScreen(
    items: List<ContinueWatchingItem>,
    preferences: ContinueWatchingPreferencesUiState,
    title: String,
    onBack: () -> Unit,
    onItemClick: (ContinueWatchingItem) -> Unit,
    onItemLongPress: (ContinueWatchingItem) -> Unit,
    onRemove: (List<ContinueWatchingItem>) -> Unit,
) {
    var selecting by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val selectedItems = if (selecting) items.filter { continueWatchingItemKey(it) in checked } else emptyList()
    val clearSelection = { selecting = false; checked = emptyList() }
    PlatformBackHandler(LocalScreenActive.current && selecting, onBack = clearSelection)

    Column(Modifier.fillMaxSize()) {
        NuvioScreenHeader(title, onBack = if (selecting) clearSelection else onBack) {
            IconButton(
                enabled = items.isNotEmpty(),
                onClick = { if (selecting) clearSelection() else selecting = true },
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    stringResource(Res.string.cn_continue_watching_select_remove),
                    tint = MaterialTheme.nuvio.colors.textPrimary.copy(alpha = if (items.isEmpty()) 0.38f else 1f),
                )
            }
        }
        if (selecting) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = clearSelection) { Text(stringResource(Res.string.action_cancel)) }
                TextButton(
                    enabled = selectedItems.isNotEmpty(),
                    onClick = {
                        onRemove(selectedItems)
                        clearSelection()
                    },
                ) { Text(stringResource(Res.string.cn_continue_watching_remove_selected, selectedItems.size)) }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val layout = rememberContinueWatchingLayout(maxWidth.value, rememberPosterCardStyleUiState())
            NuvioScreen(topPadding = 8.dp, horizontalPadding = 12.dp, itemSpacing = layout.itemGap) {
                if (items.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.cn_continue_watching_empty),
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.nuvio.colors.textMuted,
                        )
                    }
                }
                items(items, key = ::continueWatchingItemKey) { item ->
                    val key = continueWatchingItemKey(item)
                    val selected = key in checked
                    val toggle = { checked = if (selected) checked - key else checked + key }
                    Row(
                        Modifier.fillMaxWidth().animateItem(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ContinueWatchingWideCard(
                            item = item,
                            layout = layout,
                            useEpisodeThumbnails = preferences.useEpisodeThumbnails,
                            blurNextUp = preferences.blurNextUp,
                            onClick = if (selecting) toggle else ({ onItemClick(item) }),
                            onLongClick = if (selecting) null else ({ onItemLongPress(item) }),
                            modifier = Modifier.weight(1f),
                        )
                        if (selecting) Checkbox(checked = selected, onCheckedChange = { toggle() })
                    }
                }
            }
        }
    }
}
