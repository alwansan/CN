package com.nuvio.app.features.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun CinemanaAccountAvatar(version: Long, modifier: Modifier) {
    Icon(Icons.Default.Person, contentDescription = null, modifier = modifier)
}

@Composable
internal actual fun CinemanaAvatarSettings(isTablet: Boolean) = Unit

@Composable
internal actual fun rememberCinemanaReleaseAlertsPermission(): () -> Unit = {}

internal actual fun cinemanaReleaseElapsed(date: String): String? = null
internal actual fun cinemanaAccountDate(epochMs: Long): String? = null
