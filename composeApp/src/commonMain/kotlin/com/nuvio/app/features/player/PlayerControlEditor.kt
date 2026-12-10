package com.nuvio.app.features.player

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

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
    var top by remember { mutableStateOf(settings.topControls) }
    var showAudio by remember { mutableStateOf(settings.showAudio) }
    fun move(id: String, by: Int) {
        val from = order.indexOf(id)
        val to = (from + by).coerceIn(order.indices)
        if (from != to) order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    val moveAction by rememberUpdatedState(::move)
    DialogSurface(
        title = stringResource(Res.string.cn_edit_controls),
        message = stringResource(Res.string.cn_edit_controls_hint),
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            order.mapNotNull(byId::get).forEach { action ->
                key(action.id) {
                    Row(Modifier.height(54.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.DragHandle,
                            contentDescription = null,
                            modifier = Modifier.pointerInput(action.id) {
                                var distance = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { distance = 0f },
                                ) { change, drag ->
                                    change.consume()
                                    distance += drag.y
                                    val row = 54.dp.toPx()
                                    val steps = (distance / row).toInt()
                                    if (steps != 0) {
                                        moveAction(action.id, steps)
                                        distance -= steps * row
                                    }
                                }
                            },
                        )
                        action.painter?.let { Icon(it, null) } ?: action.icon?.let { Icon(it, null) }
                        Text(action.description, modifier = Modifier.weight(1f), maxLines = 2)
                        IconButton(onClick = { move(action.id, -1) }) {
                            Icon(Icons.Rounded.ArrowUpward, stringResource(Res.string.cn_control_move_earlier))
                        }
                        IconButton(onClick = {
                            top = if (action.id in top) top - action.id else top + action.id
                        }) {
                            Icon(
                                if (action.id in top) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                                stringResource(if (action.id in top) Res.string.cn_control_bottom else Res.string.cn_control_top),
                            )
                        }
                        Switch(
                            checked = action.id !in hidden && (action.id != "audio" || showAudio),
                            onCheckedChange = { visible ->
                                hidden = if (visible) hidden - action.id else hidden + action.id
                                if (action.id == "audio") showAudio = visible
                            },
                        )
                    }
                }
            }
        }
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_done), onClick = {
                PlayerSettingsRepository.updateCinemana {
                    it.copy(controlOrder = order, topControls = top, hiddenControls = hidden, showAudio = showAudio)
                }
                onDismiss()
            })
        }
    }
}
