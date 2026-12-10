package com.nuvio.app.features.player

import android.app.Application
import com.nuvio.tv.libass.AssTrack
import java.util.concurrent.locks.ReentrantLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerSubtitleRefreshTest {
    @Test
    fun rapidSelectionDiscardsOldAssAndOffClearsTheCurrentRenderer() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val staleBody = CompletableDeferred<String>()
        val installed = CompletableDeferred<AssTrack>()
        var visible: AssTrack? = null
        val controller = SidecarSubtitleController(
            scope = this,
            getPlayer = { null },
            installAss = { AssTrack(0, ReentrantLock()) },
            updateAss = {
                visible = it
                if (it != null) installed.complete(it)
            },
        )
        val first = "https://example.test/late.ass"
        val second = "file:///enhanced.ass"
        val ass = "[Script Info]\nScriptType: v4.00+\n[Events]\nDialogue: 0,0:00:00.00,0:00:03.00,Default,,0,0,0,,Text"
        try {
            assertTrue(controller.startSidecarAddonSubtitle(first, useLibass = true, rawBodyLoader = { staleBody.await() }))
            assertTrue(controller.startSidecarAddonSubtitle(second, useLibass = true, rawBodyLoader = { ass }))
            staleBody.complete(ass)
            val track = withTimeout(5_000) { installed.await() }
            assertEquals(second, controller.activeSidecarSubtitleKey)
            assertEquals(track, visible)
            assertFalse(track.released)

            assertTrue(controller.replaceAssSubtitle(second, ass))
            assertTrue(track.released)
            val replacement = controller.assTrack
            controller.stopSidecarAddonSubtitle()
            assertTrue(replacement?.released == true)
            assertNull(visible)
            assertFalse(controller.isSidecarActive())
        } finally {
            controller.stopSidecarAddonSubtitle()
            Dispatchers.resetMain()
        }
    }
}
