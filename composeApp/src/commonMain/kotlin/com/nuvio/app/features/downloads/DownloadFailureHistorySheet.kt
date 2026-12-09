package com.nuvio.app.features.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadFailureHistorySheet(
    entries: List<DownloadFailure>,
    onDismiss: () -> Unit,
    onRemove: (Set<String>) -> Unit,
    onDetails: (DownloadDetailsTarget) -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    NuvioModalBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.cn_download_failure_history), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = { onRemove(entries.mapTo(hashSetOf(), DownloadFailure::id)) }) {
                Icon(Icons.Rounded.DeleteOutline, stringResource(Res.string.cn_download_clear_failures), tint = colors.danger)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = nuvioSafeBottomPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(entries, key = DownloadFailure::id) { entry ->
                val target = entry.target
                var menu by remember { mutableStateOf(false) }
                Surface(
                    onClick = { onDetails(target) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.nuvio.shapes.compactCard,
                    color = colors.surfaceCard,
                    contentColor = colors.textPrimary,
                ) {
                    Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(target.workTitle, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            val number = target.episode
                            if (number != null) {
                                val code = target.season?.let { "S$it E$number" } ?: "E$number"
                                val title = target.episodeTitle?.takeIf { it.isNotBlank() && it != target.workTitle }
                                Text(listOfNotNull(code, title).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text(entry.message ?: stringResource(when (entry.reason) {
                                DownloadFailureReason.Transfer -> Res.string.downloads_status_failed
                                DownloadFailureReason.MissingEpisode -> Res.string.cn_download_failure_missing_episode
                                DownloadFailureReason.MissingQuality -> Res.string.cn_download_no_qualities
                                DownloadFailureReason.Provider -> Res.string.cn_download_failure_provider
                                DownloadFailureReason.Admission -> Res.string.cn_download_failure_admission
                            }), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Rounded.MoreVert, stringResource(Res.string.cn_download_item_actions))
                            }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text(stringResource(Res.string.cn_download_view_details)) },
                                    { menu = false; onDetails(target) })
                                DropdownMenuItem({ Text(stringResource(Res.string.action_delete)) },
                                    { menu = false; onRemove(setOf(entry.id)) })
                            }
                        }
                    }
                }
            }
        }
    }
}
