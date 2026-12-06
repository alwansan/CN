package com.nuvio.app.features.downloads

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.CinemanaEpisodeMotion
import com.nuvio.app.features.details.CinemanaEpisodeMotionStyle
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.details.EpisodePreviewWindow
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.DetailSeriesContent
import com.nuvio.app.features.details.components.AnimatedEpisodePreview
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
    fun previewRetargetsWholeCardsWithoutOverlapOrMovingTheSurroundingLayout() {
        val episodes = (1..12).map { MetaVideo(id = "cn:$it", title = "Episode $it") }
        var start by mutableStateOf(2)
        var motion by mutableStateOf(CinemanaEpisodeMotion())
        val positions = mutableMapOf<String, Float>()
        var selected: MetaVideo? = null
        val count = 5
        compose.setContent {
            NuvioTheme {
                Column {
                    Text("Header", Modifier.height(80.dp))
                    val window = EpisodePreviewWindow(episodes.subList(start, start + count), start)
                    AnimatedEpisodePreview(episodes, window, motion, spacing = 8.dp) { episode, isCurrent ->
                        Text(
                            episode.title,
                            Modifier.height(60.dp)
                                .clickable(enabled = isCurrent) { selected = episode }
                                .onGloballyPositioned { coordinates ->
                                    positions[episode.id] = coordinates.positionInRoot().y
                                },
                        )
                    }
                    Text("Show all")
                }
            }
        }
        fun position(episode: MetaVideo) = compose.runOnIdle { positions.getValue(episode.id) }
        fun footerTop() = compose.onNodeWithText("Show all").fetchSemanticsNode().positionInRoot.y
        fun changeSelection(index: Int, style: CinemanaEpisodeMotionStyle = motion.style) {
            compose.runOnUiThread {
                start = index
                motion = motion.copy(style = style)
                Snapshot.sendApplyNotifications()
            }
        }
        val slotTop = position(episodes[2])
        val initialMiddle = position(episodes[4])
        val stride = position(episodes[5]) - initialMiddle
        val initialFooterTop = footerTop()
        compose.mainClock.autoAdvance = false
        changeSelection(4)
        compose.mainClock.advanceTimeBy(112)
        val movingMiddle = position(episodes[4])
        assertTrue(movingMiddle < initialMiddle && movingMiddle > slotTop)
        assertEquals(stride, position(episodes[5]) - movingMiddle)
        compose.onAllNodesWithText("Episode 5", useUnmergedTree = true).assertCountEquals(1)
        assertEquals(initialFooterTop, footerTop())

        // Reverse direction before the first move has settled.
        changeSelection(1)
        compose.mainClock.advanceTimeBy(112)
        assertTrue(position(episodes[4]) > movingMiddle)
        assertEquals(stride, position(episodes[5]) - position(episodes[4]))
        compose.onAllNodesWithText("Episode 5", useUnmergedTree = true).assertCountEquals(1)
        assertEquals(initialFooterTop, footerTop())
        compose.mainClock.advanceTimeBy(350)
        assertEquals(slotTop, position(episodes[1]))

        changeSelection(7, CinemanaEpisodeMotionStyle.Fade)
        compose.mainClock.advanceTimeBy(350)
        assertEquals(slotTop, position(episodes[7]))
        compose.onNodeWithText("Episode 2").assertDoesNotExist()

        changeSelection(1, CinemanaEpisodeMotionStyle.Off)
        compose.mainClock.advanceTimeBy(112)
        assertEquals(slotTop, position(episodes[1]))
        compose.onNodeWithText("Episode 8").assertDoesNotExist()
        assertEquals(initialFooterTop, footerTop())
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Episode 2").performClick()
        compose.runOnIdle { assertEquals(episodes[1], selected) }
    }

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
