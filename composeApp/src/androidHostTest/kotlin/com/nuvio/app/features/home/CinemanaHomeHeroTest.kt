package com.nuvio.app.features.home

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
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
        val titleBounds = compose.onNodeWithText(title.name).getUnclippedBoundsInRoot()
        val detailsBounds = details.getUnclippedBoundsInRoot()
        val genreBounds = compose.onNodeWithText("Horror").getUnclippedBoundsInRoot()
        assertTrue(hero.right - hero.left > hero.bottom - hero.top)
        assertTrue(detailsBounds.top >= titleBounds.bottom)
        assertTrue(detailsBounds.left >= genreBounds.right)
        details.performClick()
        compose.runOnIdle { assertEquals(title.id, opened?.id) }
    }
}
