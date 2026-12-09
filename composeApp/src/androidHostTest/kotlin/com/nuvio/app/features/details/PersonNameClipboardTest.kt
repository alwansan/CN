package com.nuvio.app.features.details

import android.app.Application
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.NuvioToastController
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS-w411dp-h891dp")
class PersonNameClipboardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tappingTheDisplayedCastNameCopiesItEvenWithoutAFilmography() {
        val name = "اسم الممثل التجريبي"
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        NuvioToastController.dismiss()
        try {
            compose.setContent {
                NuvioTheme {
                    PersonDetailScreen(
                        personId = 0,
                        personName = name,
                        cinemanaPersonId = "offline-fixture",
                        onBack = {},
                        onOpenMeta = {},
                    )
                }
            }
            compose.onNodeWithText("Retry").assertIsDisplayed()
            compose.onNodeWithText(name).assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(name, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
                assertEquals("Name copied", NuvioToastController.currentToast.value?.message)
            }
        } finally {
            NuvioToastController.dismiss()
        }
    }
}
