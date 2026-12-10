package com.nuvio.app.features.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.MaterialTheme
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.settings.SettingsSliderRow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal fun List<PlayerControlAction>.orderedBy(order: List<String>): List<PlayerControlAction> {
    val ranks = order.withIndex().associate { it.value to it.index }
    return sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
}

@Composable
internal fun PlayerControlEditor(
    settings: CinemanaPlaybackSettings,
    actions: List<PlayerControlAction>,
    onDismiss: () -> Unit,
) {
    val byId = actions.filter { it.id.isNotEmpty() }.associateBy { it.id }
    var order by remember { mutableStateOf((settings.controlOrder + byId.keys).distinct()) }
    var hidden by remember { mutableStateOf(settings.hiddenControls) }
    var showAudio by remember { mutableStateOf(settings.showAudio) }
    var showPrevious by remember { mutableStateOf(settings.showPrevious) }
    var showNext by remember { mutableStateOf(settings.showNext) }
    var showMultiSkip by remember { mutableStateOf(settings.showMultiSkip) }
    var collapsedCount by remember { mutableStateOf(settings.collapsedControlCount) }
    val rows = order.mapNotNull(byId::get)
    fun move(fromId: String, toId: String) {
        val from = order.indexOf(fromId)
        val to = order.indexOf(toId)
        if (from >= 0 && to >= 0 && from != to) {
            order = order.toMutableList().apply { add(to, removeAt(from)) }
        }
    }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        move(from.key.toString(), to.key.toString())
    }
    val moveUp = stringResource(Res.string.cn_control_move_earlier)
    val moveDown = stringResource(Res.string.cn_control_move_later)
    val save = {
        PlayerSettingsRepository.updateCinemana {
            it.copy(
                controlOrder = order,
                hiddenControls = hidden - setOf("audio", "previous", "next", "multiSkip"),
                showAudio = showAudio,
                showPrevious = showPrevious,
                showNext = showNext,
                showMultiSkip = showMultiSkip,
                collapsedControlCount = collapsedCount,
            )
        }
        onDismiss()
    }
    val settingsContent: @Composable () -> Unit = {
        PlayerPanelHeader(stringResource(Res.string.cn_edit_controls), Modifier.padding(12.dp))
        Text(
            text = stringResource(Res.string.cn_edit_controls_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        SettingsSliderRow(
            title = stringResource(Res.string.cn_controls_visible_count),
            value = collapsedCount,
            valueText = { if (it == 24) stringResource(Res.string.cn_controls_all) else "$it" },
            valueRange = 0..24,
            step = 1,
            isTablet = false,
            onValueChange = { collapsedCount = it },
        )
    }
    val listContent: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, state = listState) {
            items(rows, key = { it.id }) { action ->
                ReorderableItem(reorderState, key = action.id) { dragging ->
                    val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "controlDragElevation")
                    val index = rows.indexOf(action)
                    val dragHandle = Modifier.size(44.dp).draggableHandle()
                    Surface(shadowElevation = elevation) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics {
                                customActions = buildList {
                                    rows.getOrNull(index - 1)?.let { previous ->
                                        add(CustomAccessibilityAction(moveUp) { move(action.id, previous.id); true })
                                    }
                                    rows.getOrNull(index + 1)?.let { next ->
                                        add(CustomAccessibilityAction(moveDown) { move(action.id, next.id); true })
                                    }
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                        Icon(
                            Icons.Rounded.DragHandle,
                            contentDescription = null,
                            modifier = dragHandle,
                        )
                        action.painter?.let { Icon(it, null) } ?: action.icon?.let { Icon(it, null) }
                        Text(action.description, modifier = Modifier.weight(1f), maxLines = 2)
                        IconButton(enabled = index > 0, onClick = { move(action.id, rows[index - 1].id) }) {
                            Icon(Icons.Rounded.ArrowUpward, moveUp)
                        }
                        Switch(
                            checked = action.id !in hidden && when (action.id) {
                                "audio" -> showAudio
                                "previous" -> showPrevious
                                "next" -> showNext
                                "multiSkip" -> showMultiSkip
                                else -> true
                            },
                            onCheckedChange = { visible ->
                                hidden = if (visible) hidden - action.id else hidden + action.id
                                when (action.id) {
                                    "audio" -> showAudio = visible
                                    "previous" -> showPrevious = visible
                                    "next" -> showNext = visible
                                    "multiSkip" -> showMultiSkip = visible
                                }
                            },
                        )
                        }
                    }
                }
            }
        }
    }
    PlayerSidePanel(visible = true, onDismiss = onDismiss, physicalRight = true, widthFraction = 0.78f) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
            val originalDirection = LocalLayoutDirection.current
            if (maxWidth > 495.dp) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalLayoutDirection provides originalDirection) {
                            listContent(Modifier.weight(0.58f))
                        }
                        Column(Modifier.weight(0.42f).verticalScroll(rememberScrollState())) {
                            CompositionLocalProvider(LocalLayoutDirection provides originalDirection) {
                                settingsContent()
                                PlayerDialogButton(stringResource(Res.string.action_done), save, Modifier.fillMaxWidth().padding(12.dp))
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) { settingsContent() }
                    listContent(Modifier.weight(1f))
                    PlayerDialogButton(stringResource(Res.string.action_done), save, Modifier.fillMaxWidth().padding(12.dp))
                }
            }
        }
    }
}
