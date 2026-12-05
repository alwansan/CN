package com.nuvio.app.features.downloads

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioFastScrollbar
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w390dp-h844dp")
class DownloadFastScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun dragsAcrossALongRtlListInBothDirections() {
        lateinit var state: LazyListState
        compose.setContent {
            state = rememberLazyListState()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                        items(220) { Text("Episode ${it + 1}", Modifier.height(56.dp)) }
                    }
                    NuvioFastScrollbar(state, Modifier.align(Alignment.CenterEnd).testTag("fast-scroll"))
                }
            }
        }
        val bar = compose.onNodeWithTag("fast-scroll")
        bar.performTouchInput {
            down(Offset(center.x, 3f))
            moveTo(Offset(center.x, height - 2f))
            up()
        }
        compose.runOnIdle {
            assertTrue(state.firstVisibleItemIndex >= 200)
            assertFalse(state.canScrollForward)
        }
        bar.performTouchInput {
            down(Offset(center.x, height - 3f))
            moveTo(Offset(center.x, 2f))
            up()
        }
        compose.runOnIdle { assertFalse(state.canScrollBackward) }
    }
}
