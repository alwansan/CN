package com.nuvio.app.features.downloads

import androidx.compose.runtime.Composable

@Composable
internal actual fun CinemanaDownloadControls() = Unit

@Composable
internal actual fun rememberCinemanaDownloadAccess(): ((() -> Unit) -> Unit)? = null

@Composable
internal actual fun rememberCinemanaPowerAccess(): ((() -> Unit) -> Unit)? = null
