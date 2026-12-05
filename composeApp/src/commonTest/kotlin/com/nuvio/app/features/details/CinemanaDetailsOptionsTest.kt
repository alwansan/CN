package com.nuvio.app.features.details

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.nuvio.app.features.details.components.clampPosterPan
import com.nuvio.app.features.details.components.posterPreviewBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        assertEquals(MetaEpisodeCardStyle.Horizontal, effective.episodeCardStyle)
        assertEquals(130, effective.cinemana.titleFontPercent)
        assertEquals(90, effective.cinemana.contentFontPercent)
        assertEquals(MetaEpisodeCardStyle.Horizontal, settings.forDetails(isCinemana = false).episodeCardStyle)
        assertEquals(
            MetaEpisodeCardStyle.List,
            settings.copy(episodeCardStyle = MetaEpisodeCardStyle.List).forDetails(isCinemana = true).episodeCardStyle,
        )
    }

    @Test
    fun similarPreviewDefaultsToSixAndKeepsHorizontalModeIndependent() {
        assertEquals(6, CinemanaDetailsOptions().similarPreviewCount)
        val settings = CinemanaDetailsOptions(similarPreviewCount = 8, similarHorizontal = true).normalized()
        assertEquals(8, settings.similarPreviewCount)
        assertTrue(settings.similarHorizontal)
        assertEquals(6, settings.copy(similarPreviewCount = 99).normalized().similarPreviewCount)
    }

    @Test
    fun detailsKeepOriginalCinemanaArtworkSeparateFromTheThumbnail() {
        val details = MetaDetailsParser.parse(
            """
            {"meta":{"id":"alwan.cinemana:1","type":"movie","name":"Film",
              "poster":"https://example.test/thumbnail.jpg","originalArtwork":"https://example.test/original.jpg"}}
            """.trimIndent(),
        )
        assertEquals("https://example.test/original.jpg", details.cinemanaOriginalArtwork)
        assertEquals("https://example.test/thumbnail.jpg", details.poster)
    }

    @Test
    fun seasonSwipesRespectLayoutDirectionAndDoNotWrap() {
        val seasons = listOf(1, 2, 4)
        assertEquals(4, seasonAfterSwipe(seasons, 2, 70f, 48f, rtl = true))
        assertEquals(1, seasonAfterSwipe(seasons, 2, 70f, 48f, rtl = false))
        assertEquals(2, seasonAfterSwipe(seasons, 4, -70f, 48f, rtl = true))
        assertNull(seasonAfterSwipe(seasons, 4, 70f, 48f, rtl = true))
        assertNull(seasonAfterSwipe(seasons, 2, 30f, 48f, rtl = false))
    }

    @Test
    fun posterHitAreaFollowsZoomAndPan() {
        val artwork = Size(300f, 450f)
        val viewport = Size(400f, 700f)
        val initial = posterPreviewBounds(artwork, viewport, 1f, Offset.Zero)
        assertFalse(initial.contains(Offset(25f, 350f)))
        assertTrue(initial.contains(Offset(200f, 350f)))

        val pan = clampPosterPan(Offset(220f, -200f), artwork, viewport, 2f)
        assertEquals(Offset(100f, -100f), pan)
        val zoomed = posterPreviewBounds(artwork, viewport, 2f, pan)
        assertTrue(zoomed.contains(Offset(25f, 350f)))
        assertFalse(zoomed.contains(Offset(200f, 710f)))
    }
}
