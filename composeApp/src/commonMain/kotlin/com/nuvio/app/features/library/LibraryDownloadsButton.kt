package com.nuvio.app.features.library

import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.downloads.DownloadStatus
import com.nuvio.app.features.downloads.DownloadsRepository

@Composable
internal fun LibraryDownloadsIndicator() {
    val state by remember {
        DownloadsRepository.ensureLoaded()
        DownloadsRepository.uiState
    }.collectAsStateWithLifecycle()
    val unseen by DownloadsRepository.hasUnseenCompleted.collectAsStateWithLifecycle()
    if (unseen || state.items.any { it.status == DownloadStatus.Downloading }) {
        Badge(containerColor = MaterialTheme.nuvio.colors.accent)
    }
}
