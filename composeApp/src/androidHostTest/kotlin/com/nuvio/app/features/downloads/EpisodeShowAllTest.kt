package com.nuvio.app.features.downloads

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.DetailSeriesContent
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS-w411dp-h891dp")
class EpisodeShowAllTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun verticalStyleOpensTheFullSearchableList() = verifyLookup(MetaEpisodeCardStyle.List)

    @Test
    fun horizontalStyleOpensTheSameSearchableList() = verifyLookup(MetaEpisodeCardStyle.Horizontal)

    @Test
    fun verticalSelectionKeepsNearStartRowsAndCentersLaterEpisodes() {
        val episodes = (1..9).map { number ->
            MetaVideo(
                id = "alwan.cinemana:$number", title = "Clip $number",
                thumbnail = "file:///missing-thumbnail-$number.jpg", season = 1, episode = number,
            )
        }
        var opened: MetaVideo? = null
        compose.setContent {
            var selected by remember { mutableStateOf<MetaVideo?>(null) }
            NuvioTheme {
                DetailSeriesContent(
                    meta = MetaDetails(id = "alwan.cinemana:100", type = "series", name = "Fixture", videos = episodes),
                    episodeCardStyle = MetaEpisodeCardStyle.List,
                    episodeShowAllEnabled = true,
                    selectedEpisodeId = selected?.id,
                    onEpisodeClick = {
                        if (selected == it) opened = it
                        else selected = it
                    },
                    onEpisodeArtworkClick = { selected = it; opened = it },
                )
            }
        }
        val second = compose.onNodeWithText("Clip 2")
        val initialTop = second.fetchSemanticsNode().boundsInRoot.top
        second.performClick()
        compose.onNodeWithText("Clip 1").assertIsDisplayed()
        compose.onNodeWithText("Clip 3").assertIsDisplayed()
        assertEquals(initialTop, second.fetchSemanticsNode().boundsInRoot.top)
        compose.runOnIdle { assertEquals(null, opened) }
        second.performClick()
        compose.runOnIdle { assertEquals(episodes[1], opened) }
        compose.onNodeWithContentDescription("Clip 3").performClick()
        compose.runOnIdle { assertEquals(episodes[2], opened) }
        compose.onNodeWithText("Clip 5").performClick()
        compose.onNodeWithText("Clip 2").assertDoesNotExist()
        compose.onNodeWithText("Clip 3").assertIsDisplayed()
        compose.onNodeWithText("Clip 7").assertExists()
        compose.onNode(hasText("Show all") and hasClickAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("1")
        compose.onNodeWithText("Clip 1").assertIsDisplayed()
    }

    private fun verifyLookup(cardStyle: MetaEpisodeCardStyle) {
        val episodes = (1..7).map { number ->
            MetaVideo(
                id = "alwan.cinemana:$number",
                title = "Fixture clip $number",
                season = 1,
                episode = number,
            )
        }
        var opened: MetaVideo? = null
        compose.setContent {
            NuvioTheme {
                Column {
                    DetailSeriesContent(
                        meta = MetaDetails(id = "alwan.cinemana:100", type = "series", name = "Fixture", videos = episodes),
                        episodeCardStyle = cardStyle,
                        episodeShowAllEnabled = true,
                        onEpisodeClick = { opened = it },
                    )
                }
            }
        }
        compose.onNode(hasText("Show all") and hasClickAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("٧")
        compose.onNodeWithText("Fixture clip 7").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(episodes.last(), opened) }
    }
}
