package com.nuvio.app.features.cinemana

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.streams.StreamItem

internal actual suspend fun fetchBuiltinCinemana(url: String): String = error("The embedded provider is available in the Android full distribution")
internal actual val builtinCinemanaAvailable: Boolean = false
internal actual suspend fun resolveCinemanaDownloadWave(
    meta: MetaDetails,
    episodes: List<MetaVideo>,
    includeSubtitles: Boolean,
    onEpisode: suspend (MetaVideo, List<StreamItem>, Int) -> Unit,
) = Unit
