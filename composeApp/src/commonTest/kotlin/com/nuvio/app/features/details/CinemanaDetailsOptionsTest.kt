package com.nuvio.app.features.details

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CinemanaDetailsOptionsTest {
    private val manual = MetaScreenSectionKey.entries.reversed().mapIndexed { index, key ->
        MetaScreenSectionItem(key, key.name, "", enabled = key != MetaScreenSectionKey.EPISODES, order = index, tabGroup = 1)
    }

    @Test
    fun cinemanaOrderDoesNotOverwriteSavedSectionsOrOtherTitles() {
        val settings = MetaScreenSettingsUiState(
            items = manual,
            tabLayout = true,
            cinemana = CinemanaDetailsOptions(sectionsEnabled = true, similarEnabled = false),
        )
        val effective = settings.forDetails(isCinemana = true)
        assertFalse(effective.tabLayout)
        assertEquals(
            listOf("ACTIONS", "OVERVIEW", "TRAILERS", "EPISODES", "CAST", "DETAILS"),
            effective.items.map { it.key.name },
        )
        assertTrue(effective.items.all { it.enabled && it.tabGroup == null })
        assertEquals(manual, settings.forDetails(isCinemana = false).items)
        val switchedOff = settings.copy(cinemana = settings.cinemana.copy(sectionsEnabled = false))
        assertTrue(switchedOff.forDetails(isCinemana = true).tabLayout)
        assertEquals(manual, switchedOff.forDetails(isCinemana = true).items)
    }

    @Test
    fun layoutAndTitleScaleAreIndependentOfSectionPreset() {
        val settings = MetaScreenSettingsUiState(
            items = manual,
            cinemana = CinemanaDetailsOptions(layoutEnabled = true, titleFontPercent = 130, contentFontPercent = 90),
        )
        val effective = settings.forDetails(isCinemana = true)
        assertEquals(manual, effective.items)
        assertEquals(MetaEpisodeCardStyle.List, effective.episodeCardStyle)
        assertEquals(130, effective.cinemana.titleFontPercent)
        assertEquals(90, effective.cinemana.contentFontPercent)
        assertEquals(MetaEpisodeCardStyle.Horizontal, settings.forDetails(isCinemana = false).episodeCardStyle)
    }
}
