package com.nuvio.app.features.home.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape

@Composable
fun HomePosterCard(
    item: MetaPreview,
    modifier: Modifier = Modifier,
    useLandscapeBackdropMode: Boolean = false,
    isWatched: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    showLandscapeOverlay: Boolean = true,
) {
    val posterCardStyle = rememberPosterCardStyleUiState()
    val artwork = item.posterArtwork(posterCardStyle, useLandscapeBackdropMode)
    NuvioPosterCard(
        title = item.name,
        imageUrl = artwork.imageUrl,
        modifier = modifier,
        fallbackImageUrl = artwork.fallbackUrl,
        shape = artwork.shape,
        detailLine = item.releaseInfo?.takeIf { !artwork.useLandscapeMode || posterCardStyle.showImdbRating }
            ?.let { formatReleaseDateForDisplay(it) },
        showTitleBelow = !posterCardStyle.hideLabelsEnabled,
        bottomLeftLogoUrl = item.logo.takeIf { artwork.showLandscapeOverlay && showLandscapeOverlay },
        bottomLeftText = item.name.takeIf {
            artwork.showLandscapeOverlay && showLandscapeOverlay && item.logo.isNullOrBlank() && !posterCardStyle.hideLabelsEnabled
        },
        isWatched = isWatched,
        onClick = onClick,
        onLongClick = onLongClick,
        imdbRating = item.imdbRating,
    )
}

internal data class PosterArtwork(
    val imageUrl: String?,
    val fallbackUrl: String?,
    val shape: NuvioPosterShape,
    val showLandscapeOverlay: Boolean,
    val useLandscapeMode: Boolean,
)

internal fun MetaPreview.posterArtwork(style: PosterCardStyleUiState, forceLandscape: Boolean = false): PosterArtwork {
    val landscape = forceLandscape || style.catalogLandscapeModeEnabled
    val customLandscape = landscapePoster.takeUnless { style.alwaysShowLandscapeClearlogo }
    return PosterArtwork(
        imageUrl = if (landscape) customLandscape ?: banner ?: poster else poster,
        fallbackUrl = if (landscape && !customLandscape.isNullOrBlank()) banner ?: rawPosterUrl else rawPosterUrl,
        shape = if (landscape) NuvioPosterShape.Landscape else posterShape.toNuvioPosterShape(),
        showLandscapeOverlay = landscape && customLandscape.isNullOrBlank(),
        useLandscapeMode = landscape,
    )
}
private fun PosterShape.toNuvioPosterShape(): NuvioPosterShape =
    when (this) {
        PosterShape.Poster -> NuvioPosterShape.Poster
        PosterShape.Square -> NuvioPosterShape.Square
        PosterShape.Landscape -> NuvioPosterShape.Landscape
    }
