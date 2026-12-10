package com.nuvio.app.features.player

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
    fun rapidSelectionDiscardsOldResponseAndOffClearsRetimedCues() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val staleBody = CompletableDeferred<String>()
        val controller = SidecarSubtitleController(
            scope = this,
            getPlayer = { null },
        )
        val first = "https://example.test/late.srt"
        val second = "file:///enhanced.srt"
        fun srt(text: String) = "1\n00:00:01,000 --> 00:00:03,000\n$text\n"
        try {
            assertTrue(controller.startSidecarAddonSubtitle(first, rawBodyLoader = { staleBody.await() }))
            val oldGeneration = controller.currentGenerationFor(first)
            assertTrue(controller.startSidecarAddonSubtitle(second, rawBodyLoader = { srt("Enhanced") }))
            staleBody.complete(srt("Late response"))
            withTimeout(5_000) {
                while (controller.sidecarTimedCues.isEmpty()) delay(10)
            }
            assertEquals(second, controller.activeSidecarSubtitleKey)
            assertEquals("Enhanced", controller.sidecarTimedCues.first().cues.first().text.toString())

            val retimed = parseSidecarTimedCuesRobust(srt("Retimed"), second).cues
            assertFalse(controller.commitPreparedSidecarSubtitle(first, second, retimed, oldGeneration))
            assertTrue(controller.commitPreparedSidecarSubtitle(second, second, retimed, controller.currentGenerationFor(second)))
            assertEquals("Retimed", controller.sidecarTimedCues.first().cues.first().text.toString())
            val sameUrlRetry = CompletableDeferred<String>()
            assertTrue(controller.startSidecarAddonSubtitle(second, rawBodyLoader = { sameUrlRetry.await() }))
            assertTrue(controller.commitPreparedSidecarSubtitle(second, second, retimed, controller.currentGenerationFor(second)))
            sameUrlRetry.complete(srt("Late original response"))
            assertEquals("Retimed", controller.sidecarTimedCues.first().cues.first().text.toString())
            controller.stopSidecarAddonSubtitle()
            assertNull(controller.activeSidecarSubtitleKey)
            assertTrue(controller.sidecarTimedCues.isEmpty())
            assertFalse(controller.isSidecarActive())
        } finally {
            controller.stopSidecarAddonSubtitle()
            Dispatchers.resetMain()
        }
    }
}
