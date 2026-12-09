package com.nuvio.app.features.cinemana

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemanaSingleDownloadSheet(
    meta: MetaDetails,
    episode: MetaVideo?,
    requestAccess: (() -> Unit) -> Unit,
    onDismiss: () -> Unit,
    resumable: DownloadItem? = null,
) {
    val profile = ProfileRepository.activeProfileId
    var attempt by remember(meta.id, episode?.id) { mutableIntStateOf(0) }
    var streams by remember(meta.id, episode?.id) { mutableStateOf<List<StreamItem>?>(null) }
    var submitting by remember(meta.id, episode?.id, profile) { mutableStateOf(false) }
    val failed = stringResource(Res.string.download_failed)
    val originalQuality = stringResource(Res.string.cn_download_original_quality)
    val shape = RoundedCornerShape(12.dp)
    fun download(option: StreamItem) {
        if (submitting) return
        requestAccess onGranted@{
            if (submitting || profile != ProfileRepository.activeProfileId) return@onGranted
            submitting = true
            val result = runCatching { enqueueCinemana(meta, episode, option) }.getOrNull()
            NuvioToastController.show(result?.toastMessage() ?: failed)
            when (result) {
                DownloadEnqueueResult.Started,
                DownloadEnqueueResult.AlreadySaved,
                DownloadEnqueueResult.Replaced,
                -> onDismiss()
                else -> submitting = false
            }
        }
    }

    LaunchedEffect(meta.id, episode?.id, attempt) {
        streams = null
        streams = cinemanaSingleDownloadChoices(cinemanaDownloadStreams(meta, episode))
    }

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .padding(bottom = nuvioSafeBottomPadding(16.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val label = if (episode == null) {
                stringResource(Res.string.cn_download_movie)
            } else {
                episode.cinemanaDownloadCode() ?: stringResource(Res.string.cn_download_episode)
            }
            Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (resumable != null) {
                NuvioBottomSheetActionRow(
                    title = stringResource(Res.string.cn_download_resume_transfer),
                    onClick = {
                        if (!submitting) requestAccess {
                            if (!submitting && profile == ProfileRepository.activeProfileId) {
                                submitting = true
                                DownloadsRepository.resumeDownload(resumable.id)
                                onDismiss()
                            }
                        }
                    },
                )
            }
            val options = streams
            when {
                options == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                options.isEmpty() -> {
                    Text(stringResource(Res.string.cn_download_no_qualities))
                    TextButton(onClick = { attempt++ }) { Text(stringResource(Res.string.action_retry)) }
                }
                else -> {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(options, key = { checkNotNull(it.cinemanaVariantKey) }) { option ->
                            NuvioBottomSheetActionRow(
                                title = option.cinemanaHeight?.let { "${it}p" } ?: originalQuality,
                                onClick = { download(option) },
                                modifier = Modifier
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f), shape),
                            )
                        }
                    }
                }
            }
        }
    }
}
