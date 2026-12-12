package com.nuvio.app.features.downloads

import android.app.Application
import android.net.Uri
import android.util.Xml
import com.nuvio.app.core.storage.CpLocalAccount
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.features.localaccount.AccountList
import com.nuvio.app.features.localaccount.CinemanaAccountStorage
import com.nuvio.app.features.player.MaxSubtitleFontBytes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
    fun stagesCpProfileAsALocalCnProfile() {
        val context = RuntimeEnvironment.getApplication()
        LocalProfileFiles.stageCpAccount(context, CpLocalAccount.read(cpArchive(3).inputStream()))

        val file = File(context.filesDir, "cn-profile-import.bin")
        val account = file.inputStream().use(CpLocalAccount::read)
        val entries = LocalProfileFiles.preferenceEntries(account)
        run {
            fun preference(file: String): String {
                return entries.getValue(file).inputStream().use { stream ->
                    val parser = Xml.newPullParser()
                    parser.setInput(stream, "UTF-8")
                    parser.nextTag()
                    parser.nextTag()
                    parser.nextText()
                }
            }
            val payload = Json.parseToJsonElement(preference("nuvio_profile_cache")).jsonObject
            val restored = checkNotNull(payload["profiles"]).jsonArray.single().jsonObject
            assertEquals("حساب اختبار", restored.getValue("name").jsonPrimitive.content)
            assertEquals(restored.getValue("user_id").jsonPrimitive.content, preference("nuvio_auth"))
        }
    }

    @Test
    fun importsCpZipAndRawFilesEvenAfterAlreadyApplyingAnImport() {
        val context = RuntimeEnvironment.getApplication()
        val subscribed = CpLocalAccount.Row("12", "Series", 0, "{}")
        val cp = CpLocalAccount(
            name = "Imported",
            lists = mapOf(CpLocalAccount.Section.SUBSCRIPTION to listOf(subscribed)),
            known = mapOf("12" to listOf("123")),
        )
        val raw = File(context.cacheDir, "account.bin").apply { writeBytes(cp.encode()) }
        val archive = File(context.cacheDir, "Cinemana-account-20261028-214611.zip").apply {
            ZipOutputStream(outputStream()).use {
                it.putNextEntry(ZipEntry("account.bin"))
                it.write(raw.readBytes())
                it.closeEntry()
            }
        }
        for (file in listOf(archive, raw)) {
            LocalProfileFiles.stageImport(context, Uri.fromFile(file))
            LocalProfileFiles.applyPending(context)
            val state = checkNotNull(CinemanaAccountStorage.stored(context))
            val subscription = state.entries(AccountList.Subscriptions).single()
            assertEquals("Imported", state.name)
            assertEquals("alwan.cinemana:12", subscription.id)
            assertEquals(setOf("alwan.cinemana:123"), subscription.importedKnownEpisodes)
        }
    }

    @Test
    fun preservesCpListsAndLargeCnStateInTheSameBinaryRecord() {
        val favorites = listOf(CpLocalAccount.Row("42", "فيلم", 0, "{}"))
        val original = CpLocalAccount("حساب", lists = mapOf(CpLocalAccount.Section.FAVORITE to favorites))
        val profileBytes = "حساب اختبار".repeat(8000).encodeToByteArray()
        val saved = original.withPreferences(mapOf("nuvio_profile_cache" to profileBytes)).encode()
        val restored = CpLocalAccount.read(saved)
        assertEquals(favorites, restored.lists[CpLocalAccount.Section.FAVORITE])
        kotlin.test.assertContentEquals(profileBytes, restored.preferences().getValue("nuvio_profile_cache"))
    }

    @Test
    fun portableArchiveAcceptsAFontAtTheSameLimitAsTheImporter() {
        val key = "cn_subfont_custom-3d0db1ea-54fa-4278-97a2-11412ba19c1d"
        val bytes = ByteArray(MaxSubtitleFontBytes) { it.toByte() }
        val archive = CpLocalAccount("حساب").withPreferences(mapOf(key to bytes)).encode()
        val restored = LocalProfileFiles.preferenceEntries(CpLocalAccount.read(archive))
        kotlin.test.assertContentEquals(bytes, restored.getValue(key))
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
