package com.nuvio.app.features.details.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale

@Composable
internal fun rememberCinemanaArtworkRequest(url: String): ImageRequest {
    val context = LocalPlatformContext.current
    return remember(context, url) {
        ImageRequest.Builder(context)
            .data(url)
            .size(2304)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            // Keep the high-resolution decode separate from the cinematic backdrop's small bitmap.
            .memoryCacheKeyExtras(mapOf("cn_artwork" to "large"))
            .build()
    }
}
