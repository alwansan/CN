package com.nuvio.app.features.downloads

import androidx.compose.runtime.Composable

@Composable
internal expect fun CinemanaDownloadControls()

// Null on platforms without the native Cinemana downloader. The action runs
// after Android grants the tree (or immediately when a grant is still valid).
@Composable
internal expect fun rememberCinemanaDownloadAccess(): ((() -> Unit) -> Unit)?

@Composable
internal expect fun rememberCinemanaPowerAccess(): ((() -> Unit) -> Unit)?
