package com.nuvio.app.features.cinemana
internal const val CINEMANA_MANIFEST = "https://cinemana.internal/manifest.json"
internal expect suspend fun fetchBuiltinCinemana(url: String): String
