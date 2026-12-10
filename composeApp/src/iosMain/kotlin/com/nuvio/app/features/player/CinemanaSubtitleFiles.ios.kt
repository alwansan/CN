package com.nuvio.app.features.player

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberCinemanaSubtitleFiles(
    onImported: (AddonSubtitle?) -> Unit,
    onFolderChosen: (String, String) -> Unit,
): CinemanaSubtitleFiles? = null
