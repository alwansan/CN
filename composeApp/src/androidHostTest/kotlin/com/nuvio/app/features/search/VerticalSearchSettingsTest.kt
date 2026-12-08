package com.nuvio.app.features.search

import android.app.Application
import android.content.Context
import com.nuvio.app.features.home.MetaPreview
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VerticalSearchSettingsTest {
    @BeforeTest
    fun initStorage() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_search_history", Context.MODE_PRIVATE).edit().clear().commit()
        SearchHistoryStorage.initialize(context)
        SearchHistoryRepository.onProfileChanged()
        AlwanSearchSettings.setLegacyEnabled(true)
        AlwanSearchSettings.onProfileChanged()
    }

    @Test
    fun turningOffVerticalSearchRestoresDiscoverAndKeepsSavedCardPreferences() {
        assertFalse(AlwanSearchSettings.settings.value.useDiscover)
        assertTrue(AlwanSearchSettings.settings.value.useHistoryButton)

        AlwanSearchSettings.update { it.copy(enabled = false, titleFontPercent = 130) }
        AlwanSearchSettings.onProfileChanged()
        assertTrue(AlwanSearchSettings.settings.value.useDiscover)
        assertFalse(AlwanSearchSettings.settings.value.useHistoryButton)

        AlwanSearchSettings.update { it.copy(enabled = true) }
        assertEquals(130, AlwanSearchSettings.settings.value.titleFontPercent)
        assertFalse(AlwanSearchSettings.settings.value.useDiscover)
    }

    @Test
    fun oldHorizontalChoiceIsUsedBeforeTheNewSettingsAreSaved() {
        AlwanSearchSettings.setLegacyEnabled(false)
        AlwanSearchSettings.onProfileChanged()
        assertFalse(AlwanSearchSettings.settings.value.enabled)
        AlwanSearchSettings.update { it.copy(enabled = true) }
        AlwanSearchSettings.onProfileChanged()
        assertTrue(AlwanSearchSettings.settings.value.enabled)
    }

    @Test
    fun cardSlidersKeepZeroValuesAndResetToAThreeDpGap() {
        assertEquals(3, AlwanSearchSettings.settings.value.cardSpacingDp)
        assertEquals(125, AlwanSearchSettings.settings.value.cardHeightDp)
        AlwanSearchSettings.update {
            it.copy(cardHeightDp = 86, cardSpacingDp = 0, cardRadiusDp = 0, titleFontPercent = 0, metadataFontPercent = 0)
        }
        AlwanSearchSettings.onProfileChanged()

        assertEquals(
            VerticalSearchSettings(cardHeightDp = 86, cardSpacingDp = 0, cardRadiusDp = 0, titleFontPercent = 0, metadataFontPercent = 0),
            AlwanSearchSettings.settings.value,
        )
        AlwanSearchSettings.reset()
        assertEquals(VerticalSearchSettings(), AlwanSearchSettings.settings.value)
    }

    @Test
    fun openedTitlesAndTypedQueriesReloadAndDeleteIndependently() {
        val movie = MetaPreview("1", "movie", "A film", imdbRating = "8.0", rawPosterUrl = "https://example.test/a.jpg")
        val series = MetaPreview("1", "series", "A series")
        SearchHistoryRepository.recordSearch("naruto")
        SearchHistoryRepository.recordOpenedTitle(movie)
        SearchHistoryRepository.recordOpenedTitle(series)
        SearchHistoryRepository.recordOpenedTitle(movie)
        SearchHistoryRepository.onProfileChanged()

        assertEquals(listOf(movie, series), SearchHistoryRepository.openedTitles.value)
        assertEquals(listOf("naruto"), SearchHistoryRepository.uiState.value)
        SearchHistoryRepository.removeOpenedTitle(movie)
        SearchHistoryRepository.onProfileChanged()
        assertEquals(listOf(series), SearchHistoryRepository.openedTitles.value)
        assertEquals(listOf("naruto"), SearchHistoryRepository.uiState.value)
        SearchHistoryRepository.removeSearch("naruto")
        assertEquals(listOf(series), SearchHistoryRepository.openedTitles.value)
    }

    @Test
    fun clearingOneHistoryLeavesTheOtherPersisted() {
        val movie = MetaPreview("1", "movie", "A film")
        SearchHistoryRepository.recordOpenedTitle(movie)
        SearchHistoryRepository.recordSearch("one film")
        SearchHistoryRepository.clearSearches()
        SearchHistoryRepository.onProfileChanged()
        assertTrue(SearchHistoryRepository.uiState.value.isEmpty())
        assertEquals(listOf(movie), SearchHistoryRepository.openedTitles.value)

        SearchHistoryRepository.recordSearch("another film")
        SearchHistoryRepository.clearOpenedTitles()
        SearchHistoryRepository.onProfileChanged()
        assertTrue(SearchHistoryRepository.openedTitles.value.isEmpty())
        assertEquals(listOf("another film"), SearchHistoryRepository.uiState.value)
    }
}
