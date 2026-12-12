package com.nuvio.app.core.storage

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Xml
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.localaccount.CinemanaAccountState
import com.nuvio.app.features.localaccount.CinemanaAccountStorage
import com.nuvio.app.features.player.MaxSubtitleFontBytes
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import org.xmlpull.v1.XmlPullParser

/** Portable CNML accounts and migration of older CN preference archives. */
internal object LocalProfileFiles {
    val preferenceNames = setOf(
        "alwan_layout", "episode_shuffle", "nuvio_auth", "nuvio_avatar_cache",
        "nuvio_collection_mobile_settings", "nuvio_collections", "nuvio_home_catalog_settings",
        "nuvio_library", "nuvio_library_display_settings", "nuvio_meta_screen_settings",
        "nuvio_player_settings", "nuvio_poster_card_style", "nuvio_profile_cache",
        "nuvio_profile_pin_cache", "nuvio_search_history", "nuvio_season_view_mode",
        "nuvio_theme_settings", "nuvio_watch_progress", "nuvio_watched",
        "nuvio_player_track_preferences", "nuvio_card_depth_style", "nuvio_continue_watching_preferences",
        "nuvio_autosync_settings", "nuvio_downloads", "cn_download_limits", "cn_hidden_legacy_media",
        "nuvio_custom_poster_url", "nuvio_discover_selection", "nuvio_resume_prompt",
        "nuvio_sentry_settings", "nuvio_stream_badge_settings", "cn_subtitle_folders",
        CinemanaAccountStorage.preferences,
    )
    internal const val CP_AVATAR_ID = "cn:cp-avatar"
    private const val CP_AVATAR_ENTRY = "files/cn-cp-avatar.jpg"
    private const val LOCAL_ACCOUNT_ID = "cnAccountId"

    fun cpAvatarFile(context: Context): File = File(context.filesDir, CP_AVATAR_ENTRY.substringAfter('/'))

    fun initialCinemanaAccount(context: Context): CinemanaAccountState =
        runCatching { cpData(context).openRead().use(CpLocalAccount::read) }.getOrNull()
            ?.let(CpAccountProjection::localAccount)
            ?: CinemanaAccountState(name = activeProfile(context)?.takeUnless { it.automaticGuest }?.name.orEmpty())

    @Synchronized
    fun setCinemanaAvatar(context: Context, bytes: ByteArray) {
        require(bytes.size <= CpLocalAccount.MAX_AVATAR_BYTES && CpLocalAccount.isJpeg(bytes))
        writeAtomic(AtomicFile(cpAvatarFile(context)), bytes)
        LocalProfileFolder.requestSync()
    }

    @Synchronized
    fun removeCinemanaAvatar(context: Context) {
        AtomicFile(cpAvatarFile(context)).delete()
        LocalProfileFolder.requestSync()
    }

    private const val maxEntryBytes = 8 * 1024 * 1024
    private const val maxArchiveBytes = 64 * 1024 * 1024
    private const val fontPrefix = "cn_subfont_"
    private val fontId = Regex("custom-[a-f0-9-]{36}")

    private fun fontArchiveKey(name: String): String? = when {
        name == "fonts.json" -> "${fontPrefix}index"
        name.matches(fontId) -> fontPrefix + name
        else -> null
    }

    private fun fontFileName(key: String): String? = when {
        key == "${fontPrefix}index" -> "fonts.json"
        key.startsWith(fontPrefix) && key.removePrefix(fontPrefix).matches(fontId) -> key.removePrefix(fontPrefix)
        else -> null
    }

    @Synchronized
    fun needsStartupImport(context: Context): Boolean =
        pending(context).baseFile.exists() || legacyPending(context).baseFile.exists()

    @Synchronized
    fun applyPending(context: Context) {
        if (!needsStartupImport(context)) return
        val archive = pending(context)
        val account = if (archive.baseFile.exists()) archive.openRead().use(CpLocalAccount::read)
            else legacyPending(context).openRead().use(::legacyAccount)
        val entries = preferenceEntries(account)
        val base = account.withPreferences(emptyMap())
        writeAtomic(cpData(context), base.encode())
        val avatarFile = AtomicFile(cpAvatarFile(context))
        if (account.avatar.isEmpty()) avatarFile.delete() else writeAtomic(avatarFile, account.avatar)
        val fontDir = File(context.filesDir, "subtitle-fonts")
        entries.forEach { (name, bytes) ->
            val fontName = fontFileName(name)
            if (fontName != null) {
                check(fontDir.isDirectory || fontDir.mkdirs())
                writeAtomic(AtomicFile(fontDir.resolve(fontName)), bytes)
                if (fontName != "fonts.json") fontDir.resolve(".mpv-$fontName").resolve("font.ttf").delete()
                return@forEach
            }
            if (name == CP_AVATAR_ENTRY) return@forEach
            val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            readPreferences(name, bytes).forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit()) { "Unable to save local profile data" }
        }
        archive.delete()
        legacyPending(context).delete()
    }

    fun export(context: Context, uri: Uri) {
        val payload = snapshot(context).encode()
        ZipOutputStream(checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))).use { zip ->
            zip.putNextEntry(ZipEntry("account.bin"))
            zip.write(payload)
            zip.closeEntry()
        }
    }

    fun verify(context: Context, uri: Uri) {
        preferenceEntries(readImport(context, uri))
    }

    @Synchronized
    fun snapshot(context: Context, existing: CpLocalAccount? = null): CpLocalAccount {
        val base = runCatching { cpData(context).openRead().use(CpLocalAccount::read) }.getOrNull()
            ?: existing ?: CpLocalAccount("حسابي")
        val entries = linkedMapOf<String, ByteArray>()
        for (name in preferenceNames) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            val selected = when (name) {
                "nuvio_auth" -> prefs.filterKeys { it == "anonymous_user_id" }
                "nuvio_downloads" -> prefs.filterKeys { it.startsWith("cn_download_presentation_") }
                "nuvio_player_settings" -> prefs.filterKeys { it != "pending_external_playback" }
                "nuvio_watch_progress" -> prefs.mapValues { (_, value) ->
                    if (value is String) withoutPlaybackLinks(value) else value
                }
                else -> prefs
            }
            if (selected.isNotEmpty()) entries[name] = preferencesXml(selected)
        }
        File(context.filesDir, "subtitle-fonts").listFiles().orEmpty().forEach { file ->
            val archiveKey = fontArchiveKey(file.name)
            if (archiveKey != null && file.isFile && file.length() in 1..MaxSubtitleFontBytes.toLong()) {
                entries[archiveKey] = file.inputStream().use { it.readBounded(MaxSubtitleFontBytes) }
            }
        }
        require(entries.containsKey("nuvio_profile_cache")) { "Local profile is not initialized" }
        require(entries.all { (key, bytes) -> bytes.size <= entryLimit(key) })
        val profile = activeProfile(context)
        val local = CinemanaAccountStorage.stored(context)
        val localName = local?.name
        val name = localName?.trim()?.ifBlank { "حسابي" }
            ?: profile?.name?.trim()?.filterNot(Char::isISOControl)?.take(80)?.ifBlank { base.name } ?: base.name
        val avatar = cpAvatarFile(context).takeIf { it.isFile && it.length() in 1..CpLocalAccount.MAX_AVATAR_BYTES.toLong() }
            ?.readBytes()?.takeIf(CpLocalAccount::isJpeg) ?: byteArrayOf()
        val profileIndex = profile?.profileIndex ?: 1
        fun payload(store: String, key: String): String? =
            context.getSharedPreferences(store, Context.MODE_PRIVATE).getString("${key}_$profileIndex", null)
        val account = CpAccountProjection.snapshot(
            base.copy(name = name, avatar = avatar, configuration = if (!local?.accountId.isNullOrBlank()) {
                base.configuration + (LOCAL_ACCOUNT_ID to checkNotNull(local).accountId)
            } else base.configuration),
            library = payload("nuvio_library", "library_payload"),
            watched = payload("nuvio_watched", "watched_payload"),
            progress = payload("nuvio_watch_progress", "watch_progress_payload"),
        )
        return (local?.let { CpAccountProjection.snapshotLocalLists(account, it) } ?: account).withPreferences(entries)
    }

    /** A newly provisioned Guest must not block restoring an existing portable account. */
    fun canAutomaticallyRestore(context: Context): Boolean {
        val payload = cachedProfilePayload(context)
        val profiles = payload?.get("profiles")?.jsonArray.orEmpty()
        if (profiles.isEmpty()) return true
        val automaticGuest = (profiles.singleOrNull() as? JsonObject)
            ?.get("cn_automatic_guest")?.jsonPrimitive?.content == "true"
        if (!automaticGuest || cpData(context).baseFile.exists()) return false
        val local = CinemanaAccountStorage.stored(context)
        if (local != null && (local.name.isNotBlank() || local.lists.values.any { it.isNotEmpty() } || local.settings.isNotEmpty() || cpAvatarFile(context).isFile)) return false
        val userStores = listOf(
            "nuvio_library", "nuvio_watch_progress", "nuvio_watched",
            "nuvio_collections", "nuvio_search_history",
        )
        return userStores.all { context.getSharedPreferences(it, Context.MODE_PRIVATE).all.isEmpty() } &&
            listOf("download-transfers", "cn-batches").none { name ->
                File(context.filesDir, name).list()?.isNotEmpty() == true
            }
    }

    fun ownsAccount(context: Context, account: CpLocalAccount): Boolean {
        account.configuration[LOCAL_ACCOUNT_ID]?.let { return it == CinemanaAccountStorage.stored(context)?.accountId }
        val entries = account.preferences()
        val userId = entries["nuvio_auth"]?.let { readPreferences("nuvio_auth", it)["anonymous_user_id"] }
        val currentId = context.getSharedPreferences("nuvio_auth", Context.MODE_PRIVATE).getString("anonymous_user_id", null)
        if (userId != null) return userId == currentId
        return entries.isEmpty() && runCatching {
            cpData(context).openRead().use(CpLocalAccount::read).encode().contentEquals(account.encode())
        }.getOrDefault(false)
    }

    private fun cachedProfilePayload(context: Context): JsonObject? = runCatching {
        val prefs = context.getSharedPreferences("nuvio_profile_cache", Context.MODE_PRIVATE)
        Json.parseToJsonElement(checkNotNull(prefs.getString("profile_payload", null))).jsonObject
    }.getOrNull()

    private fun activeProfile(context: Context): NuvioProfile? = runCatching {
        val payload = cachedProfilePayload(context) ?: return@runCatching null
        val activeIndex = payload["activeProfileIndex"]?.jsonPrimitive?.intOrNull
        val json = Json { ignoreUnknownKeys = true }
        val profiles = payload["profiles"]?.jsonArray.orEmpty()
            .map { json.decodeFromJsonElement(NuvioProfile.serializer(), it) }
        profiles.firstOrNull { it.profileIndex == activeIndex } ?: profiles.firstOrNull()
    }.getOrNull()

    @Synchronized
    fun stageImport(context: Context, uri: Uri) = stageCpAccount(context, readImport(context, uri))

    @Synchronized
    fun stageCpAccount(context: Context, account: CpLocalAccount) {
        var entries = preferenceEntries(account)
        if (entries.isEmpty() && activeProfile(context) == null) {
            val userId = UUID.randomUUID().toString()
            val profile = NuvioProfile(
                id = userId, userId = userId, name = account.name,
                avatarId = CP_AVATAR_ID.takeIf { account.avatar.isNotEmpty() },
            )
            val payload = buildJsonObject {
                put("userId", userId)
                put("activeProfileIndex", 1)
                put("hasEverSelectedProfile", true)
                put("rememberLastProfileEnabled", true)
                putJsonArray("profiles") { add(Json.encodeToJsonElement(NuvioProfile.serializer(), profile)) }
            }
            entries = mapOf(
                "nuvio_auth" to preference("anonymous_user_id", userId),
                "nuvio_profile_cache" to preference("profile_payload", payload.toString()),
            ) + CpAccountProjection.preferences(account, ::preference)
        }
        if (CinemanaAccountStorage.preferences !in entries) {
            entries = entries + (CinemanaAccountStorage.preferences to preference(
                CinemanaAccountStorage.payload, CinemanaAccountStorage.encode(
                    CpAccountProjection.localAccount(account).copy(accountId = UUID.randomUUID().toString()),
                ),
            ))
        }
        writeAtomic(pending(context), account.withPreferences(entries).encode())
    }

    internal fun preferenceEntries(account: CpLocalAccount): Map<String, ByteArray> =
        account.preferences().filterKeys { it in preferenceNames || fontFileName(it) != null }.onEach { (name, bytes) ->
            require(bytes.size <= entryLimit(name))
            if (name in preferenceNames) readPreferences(name, bytes)
        }

    private fun entryLimit(key: String): Int = if (fontFileName(key) != null) MaxSubtitleFontBytes else maxEntryBytes

    private fun preference(key: String, value: String): ByteArray = preferencesXml(mapOf(key to value))

    private fun preferencesXml(values: Map<String, Any?>): ByteArray {
        val bytes = ByteArrayOutputStream()
        Xml.newSerializer().apply {
            setOutput(bytes, "UTF-8")
            startDocument("UTF-8", true)
            startTag(null, "map")
            for ((key, value) in values.toSortedMap()) {
                val tag = when (value) {
                    is String -> "string"
                    is Int -> "int"
                    is Long -> "long"
                    is Float -> "float"
                    is Boolean -> "boolean"
                    is Set<*> -> "set"
                    else -> continue
                }
                startTag(null, tag)
                attribute(null, "name", key)
                when (value) {
                    is String -> text(value)
                    is Set<*> -> value.filterIsInstance<String>().sorted().forEach {
                        startTag(null, "string")
                        text(it)
                        endTag(null, "string")
                    }
                    else -> attribute(null, "value", value.toString())
                }
                endTag(null, tag)
            }
            endTag(null, "map")
            endDocument()
        }
        return bytes.toByteArray()
    }

    private fun withoutPlaybackLinks(value: String): String {
        val objectValue = runCatching { Json.parseToJsonElement(value).jsonObject }.getOrNull() ?: return value
        val entries = objectValue["entries"] as? JsonArray ?: return value
        if (entries.none { it is JsonObject && "lastSourceUrl" in it }) return value
        return JsonObject(objectValue + ("entries" to JsonArray(entries.map {
            if (it is JsonObject) JsonObject(it - "lastSourceUrl") else it
        }))).toString()
    }

    private fun readImport(context: Context, uri: Uri): CpLocalAccount =
        checkNotNull(context.contentResolver.openInputStream(uri)).buffered().use { input ->
            input.mark(4)
            val legacy = input.read() == 'P'.code && input.read() == 'K'.code
            input.reset()
            if (legacy) legacyAccount(input) else CpLocalAccount.read(input)
        }

    private fun legacyAccount(input: InputStream): CpLocalAccount {
        val entries = readAccountZip(input).toMutableMap()
        entries.remove("account.bin")?.let { return CpLocalAccount.read(it) }
        val avatar = entries.remove(CP_AVATAR_ENTRY) ?: byteArrayOf()
        return CpLocalAccount("حسابي", avatar).withPreferences(entries)
    }

    private fun writeAtomic(file: AtomicFile, bytes: ByteArray) {
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun pending(context: Context) = AtomicFile(File(context.filesDir, "cn-profile-import.bin"))
    private fun legacyPending(context: Context) = AtomicFile(File(context.filesDir, "cn-profile-import.zip"))
    private fun cpData(context: Context) = AtomicFile(File(context.filesDir, "cn-local-account-data.bin"))

    private fun readAccountZip(input: InputStream): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        val buffer = ByteArray(8192)
        var total = 0
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= 2048)
                val name = entry.name.removePrefix("shared_prefs/").removeSuffix(".xml")
                val account = !entry.isDirectory && entry.name == "account.bin"
                val avatar = !entry.isDirectory && entry.name == CP_AVATAR_ENTRY
                val selected = !entry.isDirectory && entry.name == "shared_prefs/$name.xml" && name in preferenceNames
                val output = if (account || selected || avatar) ByteArrayOutputStream() else null
                val limit = if (account) CpLocalAccount.MAX_ARCHIVE_BYTES else maxEntryBytes
                while (true) {
                    val size = zip.read(buffer)
                    if (size < 0) break
                    total += size
                    require(total <= maxArchiveBytes)
                    if (output != null) {
                        require(output.size() + size <= limit)
                        output.write(buffer, 0, size)
                    }
                }
                if (output != null) {
                    val bytes = output.toByteArray()
                    if (avatar) {
                        require(CpLocalAccount.isJpeg(bytes)) { "Invalid profile avatar" }
                    } else if (selected) {
                        readPreferences(name, bytes)
                    }
                    val key = when {
                        account -> "account.bin"
                        avatar -> CP_AVATAR_ENTRY
                        else -> name
                    }
                    require(entries.put(key, bytes) == null)
                }
            }
        }
        require(entries.keys.any { it != CP_AVATAR_ENTRY }) { "No compatible profile data in archive" }
        return entries
    }

    private fun readPreferences(name: String, bytes: ByteArray): Map<String, Any> = buildMap {
        val parser = Xml.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")
        require(parser.nextTag() == XmlPullParser.START_TAG && parser.name == "map")
        while (parser.nextTag() == XmlPullParser.START_TAG) {
            val key = requireNotNull(parser.getAttributeValue(null, "name"))
            val type = parser.name
            val attribute = parser.getAttributeValue(null, "value")
            val value = when (type) {
                "string" -> parser.nextText()
                "int", "long", "float", "boolean" -> {
                    require(parser.nextTag() == XmlPullParser.END_TAG && parser.name == type)
                    when (type) {
                        "int" -> requireNotNull(attribute).toInt()
                        "long" -> requireNotNull(attribute).toLong()
                        "float" -> requireNotNull(attribute).toFloat()
                        else -> requireNotNull(attribute).toBooleanStrict()
                    }
                }
                "set" -> buildSet {
                    while (parser.nextTag() == XmlPullParser.START_TAG) {
                        require(parser.name == "string")
                        add(parser.nextText())
                    }
                    require(parser.name == "set")
                }
                else -> error("Unsupported local preference type")
            }
            if (name != "nuvio_auth" || key == "anonymous_user_id") put(key, value)
        }
        require(parser.name == "map")
    }
}
