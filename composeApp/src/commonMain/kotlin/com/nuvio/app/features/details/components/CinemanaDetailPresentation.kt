package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal val CinemanaPlayColor = Color(0xFFCC170D)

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
internal fun CinemanaHeroSummary(meta: MetaDetails, showRatings: Boolean, episodeLabel: String?) {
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
            Text(details, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        if (episodeLabel != null) {
            Text(episodeLabel, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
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
    onSave: () -> Unit,
    onSaveLong: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onWatched: () -> Unit,
    onShuffle: (() -> Unit)?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val scale = sizePercent / 100f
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
                color = if (playEnabled) CinemanaPlayColor else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (playEnabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = (52.dp * scale).coerceAtLeast(48.dp))
                        .combinedClickable(enabled = playEnabled, role = Role.Button, onClick = onPlay, onLongClick = onManualPlay)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(24.dp * scale))
                    Text(
                        playLabel,
                        color = if (playEnabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }
            CinemanaSmallAction(
                icon = if (isSaved) Icons.Default.Check else Icons.Default.Add,
                label = stringResource(Res.string.cn_details_watch_later),
                scale = scale,
                onClick = onSave,
                onLongClick = onSaveLong,
            )
        }
        Box(Modifier.align(Alignment.End)) {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Default.MoreHoriz, contentDescription = stringResource(Res.string.details_actions_menu_label))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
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
        Icon(icon, contentDescription = null, modifier = Modifier.size(25.dp * scale))
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
internal fun CinemanaPosterPreview(image: String, title: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
                .clickable(onClickLabel = stringResource(Res.string.action_close), onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = image,
                contentDescription = title,
                modifier = Modifier.fillMaxWidth(0.82f).widthIn(max = 530.dp).heightIn(max = 700.dp)
                    .padding(vertical = 42.dp),
                contentScale = ContentScale.Fit,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.action_close), tint = Color.White)
            }
        }
    }
}
