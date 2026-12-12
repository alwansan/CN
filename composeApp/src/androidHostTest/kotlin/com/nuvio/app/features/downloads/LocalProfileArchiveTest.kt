package com.nuvio.app.features.downloads

import android.app.Application
import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipFile
import com.nuvio.app.core.storage.LocalProfileFiles
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalProfileArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun archiveRestoresProfileAvatarAndWatchProgressAtStartup() {
        val context = RuntimeEnvironment.getApplication()
        val profile = context.getSharedPreferences("nuvio_profile_cache", Context.MODE_PRIVATE)
        val progress = context.getSharedPreferences("nuvio_watch_progress", Context.MODE_PRIVATE)
        val auth = context.getSharedPreferences("nuvio_auth", Context.MODE_PRIVATE)
        val profilePayload = """{"profiles":[{"profile_index":2,"name":"اختبار","avatar_color_hex":"#16A085","avatar_url":"https://example.test/avatar.png"}]}"""
        val progressPayload = """{"entries":[{"videoId":"alwan.cinemana:800101","lastPositionMs":46000}]}"""
        assertTrue(profile.edit().putString("profile_payload", profilePayload).commit())
        assertTrue(progress.edit().putString("watch_progress_payload_2", progressPayload).commit())
        assertTrue(auth.edit().putString("anonymous_user_id", "ci-local-user").putString("session", "not-portable").commit())

        val backup = Uri.fromFile(temporary.newFile("Cinemana-account-20261028-214611.zip"))
        LocalProfileFiles.export(context, backup)
        LocalProfileFiles.verify(context, backup)
        ZipFile(File(checkNotNull(backup.path))).use { zip ->
            val binary = zip.entries().toList().single()
            assertEquals("account.bin", binary.name)
            assertEquals("CNML", zip.getInputStream(binary).use { it.readNBytes(4).decodeToString() })
        }

        for (preferences in listOf(profile, progress, auth)) assertTrue(preferences.edit().clear().commit())
        LocalProfileFiles.stageImport(context, backup)
        assertTrue(LocalProfileFiles.needsStartupImport(context))
        LocalProfileFiles.applyPending(context)

        assertEquals(profilePayload, profile.getString("profile_payload", null))
        assertEquals(progressPayload, progress.getString("watch_progress_payload_2", null))
        assertEquals("ci-local-user", auth.getString("anonymous_user_id", null))
        assertFalse(auth.contains("session"))
        assertFalse(LocalProfileFiles.needsStartupImport(context))
    }
}
