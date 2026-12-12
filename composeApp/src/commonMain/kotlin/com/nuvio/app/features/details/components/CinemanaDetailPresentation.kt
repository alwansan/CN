package com.nuvio.app.features.details.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaDetailsTextScale(percent: Int, content: @Composable () -> Unit) {
    if (percent == 100) {
        content()
        return
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * (percent / 100f)),
        content = content,
    )
}

@Composable
internal fun CinemanaHeroSummary(
    meta: MetaDetails,
    showRatings: Boolean,
    episodeLabel: String?,
    selectionMotionMillis: Int,
) {
    val details = listOfNotNull(
        meta.releaseInfo?.takeIf(String::isNotBlank),
        meta.genres.take(2).joinToString(" / ").takeIf(String::isNotBlank),
        formatRuntimeForDisplay(meta.runtime),
    ).joinToString("  •  ")
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showRatings) {
            meta.imdbRating?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0.0 }?.let { rating ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    ImdbRatingSourceLabel(MaterialTheme.typography.labelMedium)
                    Text(rating, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        if (details.isNotBlank()) {
            Text(
                details,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
        }
        if (episodeLabel != null) {
            val label: @Composable (String) -> Unit = { text ->
                Text(
                    text,
                    modifier = Modifier.fillMaxWidth().then(
                        if (text == episodeLabel) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
            }
            if (selectionMotionMillis > 0) {
                Crossfade(episodeLabel, animationSpec = tween(selectionMotionMillis), label = "episode_label", content = label)
            } else label(episodeLabel)
        }
    }
}

@Composable
internal fun CinemanaDetailActions(
    playLabel: String,
    playEnabled: Boolean,
    isSaved: Boolean,
    isWatched: Boolean,
    shuffleEnabled: Boolean,
    sizePercent: Int,
    onPlay: () -> Unit,
    onManualPlay: (() -> Unit)?,
    onSave: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onWatched: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    subscription: (@Composable () -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val scale = sizePercent / 100f
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onDownload != null) {
                CinemanaSmallAction(
                    icon = Icons.Rounded.Download,
                    label = stringResource(Res.string.cn_details_download),
                    scale = scale,
                    onClick = onDownload,
                )
            }
            Surface(
                modifier = Modifier.weight(1f),
                shape = CircleShape,
                color = if (playEnabled) colors.onBackground else colors.surfaceVariant,
                contentColor = if (playEnabled) colors.background else colors.onSurface.copy(alpha = 0.38f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = (52.dp * scale).coerceAtLeast(48.dp))
                        .combinedClickable(enabled = playEnabled, role = Role.Button, onClick = onPlay, onLongClick = onManualPlay)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = appIconPainter(AppIconResource.PlayerPlay),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp * scale),
                    )
                    Text(
                        playLabel,
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }
            if (onSave != null) CinemanaSmallAction(
                icon = if (isSaved) Icons.Default.Check else Icons.Default.Add,
                label = stringResource(Res.string.cn_details_watch_later),
                scale = scale,
                onClick = onSave,
            )
        }
        if (onWatched != null || onShuffle != null) Box(Modifier.align(Alignment.End)) {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Default.MoreHoriz,
                    contentDescription = stringResource(Res.string.details_actions_menu_label),
                    tint = colors.onBackground,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (onWatched != null) DropdownMenuItem(
                    text = { Text(stringResource(if (isWatched) Res.string.hero_mark_unwatched else Res.string.hero_mark_watched)) },
                    onClick = { menuOpen = false; onWatched() },
                )
                if (onShuffle != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (shuffleEnabled) Res.string.shuffle_stop else Res.string.random_episode_title)) },
                        onClick = { menuOpen = false; onShuffle() },
                    )
                }
            }
        }
        if (subscription != null) Box(Modifier.align(Alignment.Start)) { subscription() }
    }
}

@Composable
private fun CinemanaSmallAction(
    icon: ImageVector,
    label: String,
    scale: Float,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.widthIn(min = 66.dp, max = 100.dp).heightIn(min = 48.dp)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val color = MaterialTheme.colorScheme.onBackground
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(25.dp * scale))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, textAlign = TextAlign.Center, maxLines = 2)
    }
}
