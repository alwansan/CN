package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaPlayerActions(
    actions: List<PlayerControlAction>,
    visibleCount: Int,
    width: Dp,
    overflowHeight: Dp,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = actions.take(visibleCount)
    val extra = actions.drop(visibleCount)
    var expanded by remember(extra.isNotEmpty()) { mutableStateOf(false) }
    val rows = (overflowHeight / 48.dp).toInt().coerceAtLeast(1)
    val columns = extra.chunked(rows)
    val lift by animateDpAsState(if (expanded) (-4).dp else 0.dp, label = "cinemanaToolbarLift")

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier.widthIn(max = width), horizontalAlignment = Alignment.End) {
            Row(Modifier.offset(y = lift), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) {
                    primary.forEach { CinemanaAction(it, onInteraction) }
                }
                if (extra.isNotEmpty()) {
                    PlayerAction(
                        description = stringResource(
                            if (expanded) Res.string.compose_player_fewer_actions else Res.string.compose_player_more_actions,
                        ),
                        icon = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        onClick = { expanded = !expanded; onInteraction() },
                    )
                }
            }
            AnimatedVisibility(
                visible = expanded && columns.isNotEmpty(),
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Box {
                    Row(Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true)) {
                        columns.asReversed().forEach { column ->
                            Column { column.forEach { CinemanaAction(it, onInteraction) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CinemanaAction(action: PlayerControlAction, onInteraction: () -> Unit) {
    PlayerAction(
        description = action.description,
        onClick = { onInteraction(); action.onClick() },
        icon = action.icon,
        painter = action.painter,
        iconSize = action.iconSize,
        enabled = action.enabled,
        tint = if (action.highlighted) MaterialTheme.colorScheme.primary else Color.White,
    )
}
