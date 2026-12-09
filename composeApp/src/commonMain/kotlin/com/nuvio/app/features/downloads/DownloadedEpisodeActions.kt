package com.nuvio.app.features.downloads

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal val LocalEpisodeDownloads = compositionLocalOf<Map<String, DownloadItem>> { emptyMap() }

internal fun episodeDownloads(
    workId: String,
    episodes: List<MetaVideo>,
    items: List<DownloadItem>,
): Map<String, DownloadItem> {
    val workItems = items.filter { it.parentMetaId == workId }
    val byId = workItems.groupBy(DownloadItem::videoId)
    val byNumber = workItems.groupBy { it.seasonNumber to it.episodeNumber }
    return episodes.mapNotNull { video ->
        val byEpisodeNumber = if (video.episode != null) byNumber[video.season to video.episode].orEmpty() else emptyList()
        val matching = byId[video.id].orEmpty() + byEpisodeNumber
        val selected = matching.maxWithOrNull(compareBy<DownloadItem> {
            when {
                it.status == DownloadStatus.Downloading -> 3
                it.isPlayable -> 2
                it.status == DownloadStatus.Paused -> 1
                else -> 0
            }
        }.thenBy(DownloadItem::createdAtEpochMs))
        selected?.let { video.id to it }
    }.toMap()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadedEpisodeActions(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onPlay: ((DownloadItem) -> Unit)?,
    onShow: ((String) -> Unit)?,
) {
    val profile = ProfileRepository.activeProfileId
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var deleting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val deleteFailed = stringResource(Res.string.cn_download_delete_failed)
    fun choose(action: () -> Unit) {
        if (leaving) return
        leaving = true
        scope.launch {
            dismissNuvioBottomSheet(sheet, onDismiss)
            if (profile == ProfileRepository.activeProfileId) action()
        }
    }
    if (deleting) {
        NuvioStatusModal(
            isVisible = true,
            title = stringResource(Res.string.action_delete_confirm_title),
            message = stringResource(Res.string.cn_download_delete_files_message),
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onDismiss = onDismiss,
            onConfirm = {
                if (!leaving) {
                    leaving = true
                    scope.launch {
                        if (profile == ProfileRepository.activeProfileId &&
                            DownloadsRepository.deleteDownloads(setOf(item.id)).isNotEmpty()
                        ) NuvioToastController.show(deleteFailed)
                        onDismiss()
                    }
                }
            },
        )
    } else {
        NuvioModalBottomSheet(onDismiss, sheet) {
            if (onPlay != null) NuvioBottomSheetActionRow(
                title = stringResource(Res.string.action_play),
                icon = Icons.Rounded.PlayArrow,
                onClick = { choose { onPlay(item) } },
            )
            if (onShow != null) NuvioBottomSheetActionRow(
                title = stringResource(Res.string.cn_download_show_in_library),
                icon = Icons.Rounded.Folder,
                onClick = { choose { onShow(item.id) } },
            )
            NuvioBottomSheetActionRow(
                title = stringResource(Res.string.action_delete),
                icon = Icons.Rounded.DeleteOutline,
                onClick = {
                    if (!leaving) {
                        leaving = true
                        scope.launch {
                            dismissNuvioBottomSheet(sheet) { deleting = true }
                            leaving = false
                        }
                    }
                },
            )
            Spacer(Modifier.height(nuvioSafeBottomPadding(12.dp)))
        }
    }
}
