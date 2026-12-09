package com.nuvio.app.features.cinemana

import com.nuvio.app.features.details.MetaDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal actual object CinemanaBatchDownloads {
    actual val progress = MutableStateFlow<CinemanaBatchProgress?>(null).asStateFlow()

    actual suspend fun start(meta: MetaDetails, profile: Int, choices: List<CinemanaBatchChoice>): String? = null
}
