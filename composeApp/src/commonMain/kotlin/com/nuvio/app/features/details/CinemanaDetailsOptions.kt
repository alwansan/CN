package com.nuvio.app.features.details

import kotlinx.serialization.Serializable

@Serializable
data class CinemanaDetailsOptions(
    val sectionsEnabled: Boolean = false,
    val similarEnabled: Boolean = true,
    val layoutEnabled: Boolean = false,
    val posterPreviewEnabled: Boolean = true,
    val showHeroMetadata: Boolean = true,
    val actionPercent: Int = 100,
    val contentFontPercent: Int = 100,
    val titleFontPercent: Int = 100,
    val similarPreviewCount: Int = 6,
    val similarHorizontal: Boolean = false,
) {
    internal fun normalized() = copy(
        actionPercent = actionPercent.coerceIn(75, 125),
        contentFontPercent = contentFontPercent.coerceIn(75, 150),
        titleFontPercent = titleFontPercent.coerceIn(50, 175),
        similarPreviewCount = similarPreviewCount.takeIf { it in CinemanaSimilarPreviewCounts } ?: 6,
    )
}

internal val CinemanaSimilarPreviewCounts = listOf(4, 6, 8, 10, 12)

private val cinemanaSectionOrder = listOf(
    MetaScreenSectionKey.ACTIONS,
    MetaScreenSectionKey.OVERVIEW,
    MetaScreenSectionKey.TRAILERS,
    MetaScreenSectionKey.EPISODES,
    MetaScreenSectionKey.CAST,
    MetaScreenSectionKey.DETAILS,
    MetaScreenSectionKey.MORE_LIKE_THIS,
)

internal fun MetaScreenSettingsUiState.forDetails(isCinemana: Boolean): MetaScreenSettingsUiState {
    if (!isCinemana) return copy(cinemana = CinemanaDetailsOptions())
    val usingSections = cinemana.sectionsEnabled
    val itemsByKey = items.associateBy { it.key }
    return copy(
        items = if (usingSections) {
            cinemanaSectionOrder.mapIndexedNotNull { index, key ->
                if (key == MetaScreenSectionKey.MORE_LIKE_THIS && !cinemana.similarEnabled) {
                    return@mapIndexedNotNull null
                }
                itemsByKey[key]?.copy(enabled = true, order = index, tabGroup = null)
            }
        } else {
            items
        },
        tabLayout = tabLayout && !usingSections,
    )
}
