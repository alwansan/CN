package com.nuvio.app.features.details

import kotlinx.serialization.Serializable

@Serializable
data class CinemanaDetailsOptions(
    val sectionsEnabled: Boolean = true,
    val similarEnabled: Boolean = true,
    val layoutEnabled: Boolean = true,
    val posterPreviewEnabled: Boolean = true,
    val seasonDetailsEnabled: Boolean = true,
    val showHeroMetadata: Boolean = false,
    val showFavoriteButton: Boolean = true,
    val showWatchLaterButton: Boolean = true,
    val showSubscriptionButton: Boolean = true,
    val showMarkWatched: Boolean = false,
    val actionPercent: Int = 100,
    val contentFontPercent: Int = 100,
    val titleFontPercent: Int = 75,
    val similarPreviewCount: Int = DefaultCinemanaSimilarPreviewCount,
    val similarHorizontal: Boolean = false,
    val hiddenSections: Set<MetaScreenSectionKey> = emptySet(),
    val episodeCardStyle: MetaEpisodeCardStyle? = null,
    val episodeShowAll: Boolean? = null,
    val blurUnwatchedEpisodes: Boolean? = null,
    val episodeInfoTapSelects: Boolean = true,
    val episodeDetailsEnabled: Boolean = true,
    val episodeArtworkEnabled: Boolean = true,
    val centerEpisodePreview: Boolean = true,
    val episodeMotion: CinemanaEpisodeMotion = CinemanaEpisodeMotion(),
) {
    internal fun normalized() = copy(
        actionPercent = actionPercent.coerceIn(75, 125),
        contentFontPercent = contentFontPercent.coerceIn(75, 150),
        titleFontPercent = titleFontPercent.coerceIn(50, 175),
        similarPreviewCount = similarPreviewCount.takeIf { it in CinemanaSimilarPreviewCounts } ?: DefaultCinemanaSimilarPreviewCount,
        hiddenSections = hiddenSections.intersect(CinemanaSectionOrder.toSet()),
    )
}

@Serializable
data class CinemanaEpisodeMotion(
    val style: CinemanaEpisodeMotionStyle = CinemanaEpisodeMotionStyle.Slide,
    val speed: CinemanaEpisodeMotionSpeed = CinemanaEpisodeMotionSpeed.Normal,
    val animateSelection: Boolean = true,
) {
    internal val selectionMillis: Int get() = if (animateSelection) speed.durationMillis * 2 / 3 else 0
}

@Serializable
enum class CinemanaEpisodeMotionStyle { Slide, Fade, Off }

@Serializable
enum class CinemanaEpisodeMotionSpeed(internal val durationMillis: Int) {
    Fast(180),
    Normal(300),
    Slow(440),
}

private const val DefaultCinemanaSimilarPreviewCount = 8
internal val CinemanaSimilarPreviewCounts = listOf(4, 6, 8, 10, 12)

internal fun cinemanaSimilarPreviewColumns(available: Int, previewCount: Int): Int =
    ((minOf(available, previewCount) + 1) / 2).coerceAtLeast(1)

internal val CinemanaSectionOrder = listOf(
    MetaScreenSectionKey.ACTIONS,
    MetaScreenSectionKey.OVERVIEW,
    MetaScreenSectionKey.TRAILERS,
    MetaScreenSectionKey.EPISODES,
    MetaScreenSectionKey.CAST,
    MetaScreenSectionKey.DETAILS,
    MetaScreenSectionKey.MORE_LIKE_THIS,
)

internal fun MetaScreenSettingsUiState.forDetails(isCinemana: Boolean): MetaScreenSettingsUiState {
    if (!isCinemana) return copy(cinemana = CinemanaDetailsOptions(layoutEnabled = false, sectionsEnabled = false))
    val usingSections = cinemana.sectionsEnabled
    val itemsByKey = items.associateBy { it.key }
    return copy(
        items = if (usingSections) {
            CinemanaSectionOrder.mapIndexedNotNull { index, key ->
                if (key == MetaScreenSectionKey.MORE_LIKE_THIS && !cinemana.similarEnabled) {
                    return@mapIndexedNotNull null
                }
                itemsByKey[key]?.copy(enabled = key !in cinemana.hiddenSections, order = index, tabGroup = null)
            }
        } else {
            items
        },
        tabLayout = tabLayout && !usingSections,
        episodeCardStyle = cinemana.episodeCardStyle ?: episodeCardStyle,
        episodeShowAllEnabled = cinemana.episodeShowAll ?: episodeShowAllEnabled,
        blurUnwatchedEpisodes = cinemana.blurUnwatchedEpisodes ?: blurUnwatchedEpisodes,
    )
}
