package com.nuvio.app.features.details.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import com.nuvio.app.core.ui.BackdropFocusCache
import com.nuvio.app.core.ui.BackdropFocusSampleWidth
import com.nuvio.app.core.ui.SampledPixels
import com.nuvio.app.core.ui.analyzeBackdropFocus
import com.nuvio.app.core.ui.sampleBackdropPixels
import com.nuvio.app.features.details.MetaDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
internal fun rememberCinemanaArtworkRequest(url: String): ImageRequest {
    val context = LocalPlatformContext.current
    return remember(context, url) { cinemanaArtworkRequest(context, url) }
}

private fun cinemanaArtworkRequest(context: PlatformContext, url: String): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(2304)
        .scale(Scale.FIT)
        .precision(Precision.INEXACT)
        .crossfade(false)
        // Keep the high-resolution decode separate from the cinematic backdrop's small bitmap.
        .memoryCacheKeyExtras(mapOf("cn_artwork" to "large"))
        .build()

internal data class CinemanaDetailsArtwork(
    val poster: String?,
    val background: String?,
    val original: String?,
) {
    val cover: String? get() = background ?: original ?: poster

    constructor(meta: MetaDetails) : this(meta.poster, meta.background, meta.cinemanaOriginalArtwork)

    fun applyTo(meta: MetaDetails): MetaDetails =
        meta.copy(poster = poster, background = background, cinemanaOriginalArtwork = original)
}

@Composable
internal fun rememberStableCinemanaArtwork(
    screenId: String,
    initial: CinemanaDetailsArtwork,
    requested: CinemanaDetailsArtwork?,
): CinemanaDetailsArtwork {
    val context = LocalPlatformContext.current
    var displayed by remember(screenId) { mutableStateOf(initial) }
    // Bounded to the current detail screen. Different episode URLs often hold the same cover.
    val samples = remember(screenId) { LinkedHashMap<String, SampledPixels>() }
    LaunchedEffect(screenId, context, requested) {
        val next = requested ?: return@LaunchedEffect
        val url = next.cover ?: return@LaunchedEffect
        val currentUrl = displayed.cover
        if (url == currentUrl) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val candidate = samples[url] ?: loadCoverSample(loader, context, url)?.also {
            samples[url] = it
            if (samples.size > 64) samples.remove(samples.keys.first())
        }
        val previous = currentUrl?.let {
            samples[it] ?: loadCoverSample(loader, context, it)
        }
        if (currentUrl != null && previous != null) samples[currentUrl] = previous
        if (previous != null && candidate != null && similarCinemanaCovers(previous, candidate)) return@LaunchedEffect

        // Prepare the same request the hero will use before publishing a new URL.
        val ready = loader.execute(cinemanaArtworkRequest(context, url)) as? SuccessResult ?: return@LaunchedEffect
        if (BackdropFocusCache.get(url) == null) {
            val profile = withContext(Dispatchers.Default) {
                runCatching {
                    sampleBackdropPixels(ready.image, BackdropFocusSampleWidth)?.let(::analyzeBackdropFocus)
                }.getOrNull()
            }
            if (profile != null) BackdropFocusCache.put(url, profile)
        }
        displayed = next
    }
    return displayed
}

private suspend fun loadCoverSample(loader: ImageLoader, context: PlatformContext, url: String): SampledPixels? {
    val request = ImageRequest.Builder(context).data(url).size(96).scale(Scale.FIT).build()
    val result = loader.execute(request) as? SuccessResult ?: return null
    return withContext(Dispatchers.Default) { runCatching { sampleBackdropPixels(result.image, 32) }.getOrNull() }
}

internal fun similarCinemanaCovers(first: SampledPixels, second: SampledPixels): Boolean {
    val aspectRatio = (first.width.toFloat() / first.height) / (second.width.toFloat() / second.height)
    if (aspectRatio !in 0.9f..1.1f) return false
    // Compare a normalized grid so JPEG compression and different size variants don't trigger a swap.
    val grid = 16
    var difference = 0
    var changedCells = 0
    for (row in 0 until grid) {
        for (column in 0 until grid) {
            val a = first.pixels[((2 * row + 1) * first.height / (2 * grid)) * first.width +
                (2 * column + 1) * first.width / (2 * grid)]
            val b = second.pixels[((2 * row + 1) * second.height / (2 * grid)) * second.width +
                (2 * column + 1) * second.width / (2 * grid)]
            val cell = abs((a shr 16 and 255) - (b shr 16 and 255)) +
                abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
            difference += cell
            if (cell > 90) changedCells++
        }
    }
    return difference <= grid * grid * 36 && changedCells <= grid * grid / 8
}
