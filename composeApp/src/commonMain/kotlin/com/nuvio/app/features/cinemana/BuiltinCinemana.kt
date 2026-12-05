package com.nuvio.app.features.cinemana

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.streams.StreamItem
internal const val CINEMANA_MANIFEST = "https://cinemana.internal/manifest.json"
internal const val CINEMANA_ADDON_ID = "org.alwan.cinemana"
internal const val CINEMANA_STREAM_ADDON_ID = "addon:$CINEMANA_ADDON_ID:$CINEMANA_MANIFEST"

private val cinemanaVideoId = Regex("""alwan\.cinemana:[1-9][0-9]*""")
internal fun isCinemanaVideoId(id: String): Boolean = cinemanaVideoId.matches(id)
internal expect suspend fun fetchBuiltinCinemana(url: String): String
internal expect val builtinCinemanaAvailable: Boolean

internal expect suspend fun resolveCinemanaDownloadWave(
    meta: MetaDetails,
    episodes: List<MetaVideo>,
    includeSubtitles: Boolean,
    onEpisode: suspend (MetaVideo, List<StreamItem>, Int) -> Unit,
)
