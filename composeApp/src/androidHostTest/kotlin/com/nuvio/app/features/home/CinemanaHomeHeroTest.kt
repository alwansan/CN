package com.nuvio.app.features.home

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.components.CinemanaHomeHero
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w390dp-h844dp")
class CinemanaHomeHeroTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun positionsDetailsOnTheRightOfTheLandscapeHeroAndOpensTheNativeTitle() {
        val title = MetaPreview(
            id = "alwan.cinemana:101909",
            type = "movie",
            name = "The Conjuring",
            genres = listOf("Horror"),
            releaseInfo = "2013",
        )
        var opened: MetaPreview? = null
        compose.setContent {
            MaterialTheme {
                CinemanaHomeHero(
                    state = HomeHeroState(listOf(title), showImdbRating = false, showMdbListRatings = false),
                    showMetadata = true,
                    onItemClick = { opened = it },
                    modifier = Modifier.width(360.dp).testTag("hero"),
                )
            }
        }
        val hero = compose.onNodeWithTag("hero").getUnclippedBoundsInRoot()
        val details = compose.onNodeWithText("View Details").assertIsDisplayed()
        val cover = compose.onNodeWithContentDescription("View details for ${title.name}").assertIsDisplayed()
        val titleBounds = compose.onNodeWithText(title.name).getUnclippedBoundsInRoot()
        val detailsBounds = details.getUnclippedBoundsInRoot()
        val genreBounds = compose.onNodeWithText("Horror").getUnclippedBoundsInRoot()
        assertTrue(hero.right - hero.left > hero.bottom - hero.top)
        assertTrue(detailsBounds.top >= titleBounds.bottom)
        assertTrue(detailsBounds.left >= genreBounds.right)
        assertTrue(cover.getUnclippedBoundsInRoot().top - hero.top >= 20.dp)
        details.performClick()
        compose.runOnIdle {
            assertEquals(title.id, opened?.id)
            opened = null
        }
        cover.performClick()
        compose.runOnIdle { assertEquals(title.id, opened?.id) }
    }

    @Test
    fun hidesTheTitleIndependentlyAndMovesTheWideIndicatorToTheNextCover() {
        val items = List(3) { index ->
            MetaPreview(
                id = "alwan.cinemana:${index + 1}",
                type = "movie",
                name = "Featured work $index",
                genres = listOf("Horror"),
            )
        }
        compose.setContent {
            MaterialTheme {
                CinemanaHomeHero(
                    state = HomeHeroState(items, showImdbRating = false, showMdbListRatings = false),
                    showMetadata = true,
                    showTitle = false,
                    onItemClick = {},
                    modifier = Modifier.testTag("hero"),
                )
            }
        }
        compose.onNodeWithText(items.first().name).assertDoesNotExist()
        compose.onNodeWithText("Horror").assertIsDisplayed()

        val first = compose.onNodeWithContentDescription("Featured title 1 of 3").assertIsSelected()
        val hero = compose.onNodeWithTag("hero").getUnclippedBoundsInRoot()
        val cover = compose.onNodeWithContentDescription("View details for ${items.first().name}")
        val details = compose.onNodeWithText("View Details")
        val indicator = first.getUnclippedBoundsInRoot()
        assertTrue(indicator.top > cover.getUnclippedBoundsInRoot().bottom)
        assertTrue(details.getUnclippedBoundsInRoot().bottom > cover.getUnclippedBoundsInRoot().bottom - 7.dp)
        assertTrue(hero.bottom - indicator.bottom >= 20.dp)
        val second = compose.onNodeWithContentDescription("Featured title 2 of 3")
        val before = second.getUnclippedBoundsInRoot()
        second.performClick()
        second.assertIsSelected()
        val after = second.getUnclippedBoundsInRoot()
        val inactive = first.getUnclippedBoundsInRoot()
        assertTrue(after.right - after.left > before.right - before.left)
        assertEquals(before.right - before.left, inactive.right - inactive.left)
        compose.onNodeWithContentDescription("View details for ${items[1].name}").assertIsDisplayed()
    }
}
