package com.nuvio.app.features.home

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w390dp-h844dp")
class CinemanaHomeScrollTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun restoresTheSameShelfAndOffsetWhenReturningFromDetailsWithoutRefetching() {
        val groups = List(16) { index ->
            """{"id":"cinemana-home-group-$index","name":"Shelf $index",
                "metas":[{"id":"alwan.cinemana:${index + 1}","type":"movie","name":"Title $index"}]}"""
        }
        var requests = 0
        val store = CinemanaHomeFeedStore {
            requests++
            """{"hero":[],"groups":${groups.joinToString(prefix = "[", postfix = "]")},"recent":{}}"""
        }
        lateinit var listState: LazyListState
        compose.setContent {
            var detailsOpen by remember { mutableStateOf(false) }
            val stateHolder = rememberSaveableStateHolder()
            if (detailsOpen) {
                Text("Back to Home", modifier = Modifier.clickable { detailsOpen = false })
            } else {
                stateHolder.SaveableStateProvider("home") {
                    val feed = rememberCinemanaHomeFeed(true, profileId = 1, retry = 0, store = store)
                    val state = rememberLazyListState()
                    listState = state
                    MaintainHomeScrollPosition(state, profileId = 1, showHeroSlot = false)
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                        items(feed.shelves(showGroups = false), key = HomeCatalogSection::key) { section ->
                            Text(
                                section.title,
                                Modifier.fillMaxWidth().height(112.dp).clickable { detailsOpen = true },
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Shelf 0").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { listState.requestScrollToItem(8, 32) }
        compose.onNodeWithText("Shelf 9").performClick()
        compose.onNodeWithText("Back to Home").performClick()
        compose.onNodeWithText("Shelf 9").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(8, listState.firstVisibleItemIndex)
            assertEquals(32, listState.firstVisibleItemScrollOffset)
            assertEquals(1, requests)
        }
    }
}
