package com.nuvio.app.features.downloads

import android.app.Application
import android.content.Context
import com.nuvio.app.core.storage.CpLocalAccount
import com.nuvio.app.core.storage.LocalProfileFiles
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CpLocalAccountTest {
    @Test
    fun readsSupportedCpVersionsAndRejectsTruncatedArchives() {
        for (version in 1..3) {
            val archive = cpArchive(version)
            assertEquals("حساب اختبار", CpLocalAccount.read(archive.inputStream()).name)
            assertFails { CpLocalAccount.read(archive.copyOf(archive.size - 1).inputStream()) }
        }
    }

    @Test
    fun restoresCpProfileAsALocalCnProfile() {
        val context = RuntimeEnvironment.getApplication()
        LocalProfileFiles.stageCpAccount(context, CpLocalAccount.read(cpArchive(3).inputStream()))
        LocalProfileFiles.applyPending(context)

        val profile = context.getSharedPreferences("nuvio_profile_cache", Context.MODE_PRIVATE)
        val auth = context.getSharedPreferences("nuvio_auth", Context.MODE_PRIVATE)
        val payload = Json.parseToJsonElement(checkNotNull(profile.getString("profile_payload", null))).jsonObject
        val restored = checkNotNull(payload["profiles"]).jsonArray.single().jsonObject
        assertEquals("حساب اختبار", restored.getValue("name").jsonPrimitive.content)
        assertEquals(restored.getValue("user_id").jsonPrimitive.content, auth.getString("anonymous_user_id", null))
    }

    private fun cpArchive(version: Int): ByteArray = ByteArrayOutputStream().apply {
        DataOutputStream(this).use { data ->
            data.writeInt(0x434e4d4c)
            data.writeInt(version)
            data.writeUTF("حساب اختبار")
            data.writeInt(0) // Embedded avatar.
            repeat(version + 3) { data.writeInt(0) }
            data.writeInt(0) // Episode baselines.
            data.writeInt(0) // Inbox.
            if (version >= 2) data.writeInt(0) // Configuration.
        }
    }.toByteArray()
}
