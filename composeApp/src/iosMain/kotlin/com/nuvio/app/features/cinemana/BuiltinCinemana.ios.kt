package com.nuvio.app.features.cinemana
internal actual suspend fun fetchBuiltinCinemana(url: String): String = error("The embedded provider is available in the Android full distribution")
internal actual val builtinCinemanaAvailable: Boolean = false
