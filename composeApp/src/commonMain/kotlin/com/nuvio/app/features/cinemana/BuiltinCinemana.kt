package com.nuvio.app.features.cinemana
internal const val CINEMANA_MANIFEST = "https://cinemana.internal/manifest.json"
internal const val CINEMANA_STREAM_ADDON_ID = "addon:org.alwan.cinemana:$CINEMANA_MANIFEST"
internal expect suspend fun fetchBuiltinCinemana(url: String): String
