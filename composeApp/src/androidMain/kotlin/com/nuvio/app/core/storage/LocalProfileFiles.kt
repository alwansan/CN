package com.nuvio.app.core.storage

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Xml
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import com.nuvio.app.features.profiles.NuvioProfile
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.xmlpull.v1.XmlPullParser

/** Portable local profile files. SAF keeps access limited to the file the user picks. */
internal object LocalProfileFiles {
    val preferenceNames = setOf(
        "alwan_layout", "episode_shuffle", "nuvio_auth", "nuvio_avatar_cache",
        "nuvio_collection_mobile_settings", "nuvio_collections", "nuvio_home_catalog_settings",
        "nuvio_library", "nuvio_library_display_settings", "nuvio_meta_screen_settings",
        "nuvio_player_settings", "nuvio_poster_card_style", "nuvio_profile_cache",
        "nuvio_profile_pin_cache", "nuvio_search_history", "nuvio_season_view_mode",
        "nuvio_theme_settings", "nuvio_watch_progress", "nuvio_watched",
    )
    internal const val CP_AVATAR_ID = "cn:cp-avatar"
    private const val CP_AVATAR_ENTRY = "files/cn-cp-avatar.jpg"

    fun cpAvatarFile(context: Context): File = File(context.filesDir, CP_AVATAR_ENTRY.substringAfter('/'))

    private const val maxEntryBytes = 8 * 1024 * 1024
    private const val maxArchiveBytes = 64 * 1024 * 1024
    private var startupChecked = false

    @Synchronized
    fun needsStartupImport(context: Context): Boolean {
        if (startupChecked) return false
        val exists = pending(context).baseFile.exists()
        if (!exists) startupChecked = true
        return exists
    }

    @Synchronized
    fun applyPending(context: Context) {
        if (startupChecked) return
        val archive = pending(context)
        val entries = archive.openRead().use(::readArchive)
        entries[CP_AVATAR_ENTRY]?.let { bytes ->
            val file = AtomicFile(cpAvatarFile(context))
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
        }
        entries.filterKeys { it != CP_AVATAR_ENTRY }.forEach { (name, bytes) ->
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
        startupChecked = true
    }

    fun export(context: Context, uri: Uri) {
        val directory = File(context.applicationInfo.dataDir, "shared_prefs")
        val entries = preferenceNames.mapNotNull { name ->
            val source = File(directory, "$name.xml")
            if (!source.isFile) null else {
                require(source.length() <= maxEntryBytes)
                name to source.readBytes()
            }
        }.toMap().toMutableMap()
        val avatar = cpAvatarFile(context)
        if (avatar.isFile && avatar.length() in 1..CpLocalAccount.MAX_AVATAR_BYTES.toLong()) {
            entries[CP_AVATAR_ENTRY] = avatar.readBytes()
        }
        require(entries.keys.any { it != CP_AVATAR_ENTRY } && entries.values.sumOf { it.size } <= maxArchiveBytes)
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
            writeArchive(it, entries)
        }
    }

    fun verify(context: Context, uri: Uri) {
        requireNotNull(context.contentResolver.openInputStream(uri)).use(::readArchive)
    }

    @Synchronized
    fun stageImport(context: Context, uri: Uri) {
        val entries = requireNotNull(context.contentResolver.openInputStream(uri)).use(::readArchive)
        stage(context, entries)
    }

    @Synchronized
    fun stageCpAccount(context: Context, account: CpLocalAccount) {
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
        val entries = mutableMapOf(
            "nuvio_auth" to preference("anonymous_user_id", userId),
            "nuvio_profile_cache" to preference("profile_payload", payload.toString()),
        )
        if (account.avatar.isNotEmpty()) entries[CP_AVATAR_ENTRY] = account.avatar
        stage(context, entries)
    }

    private fun preference(key: String, value: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        Xml.newSerializer().apply {
            setOutput(bytes, "UTF-8")
            startDocument("UTF-8", true)
            startTag(null, "map")
            startTag(null, "string")
            attribute(null, "name", key)
            text(value)
            endTag(null, "string")
            endTag(null, "map")
            endDocument()
        }
        return bytes.toByteArray()
    }

    private fun stage(context: Context, entries: Map<String, ByteArray>) {
        val file = pending(context)
        val output = file.startWrite()
        try {
            writeArchive(output, entries)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun pending(context: Context) = AtomicFile(File(context.filesDir, "cn-profile-import.zip"))

    private fun readArchive(input: InputStream): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        val buffer = ByteArray(8192)
        var total = 0
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= 2048)
                val name = entry.name.removePrefix("shared_prefs/").removeSuffix(".xml")
                val avatar = !entry.isDirectory && entry.name == CP_AVATAR_ENTRY
                val selected = !entry.isDirectory && entry.name == "shared_prefs/$name.xml" && name in preferenceNames
                val output = if (selected || avatar) ByteArrayOutputStream() else null
                while (true) {
                    val size = zip.read(buffer)
                    if (size < 0) break
                    total += size
                    require(total <= maxArchiveBytes)
                    if (output != null) {
                        require(output.size() + size <= maxEntryBytes)
                        output.write(buffer, 0, size)
                    }
                }
                if (output != null) {
                    val bytes = output.toByteArray()
                    if (avatar) {
                        require(CpLocalAccount.isJpeg(bytes)) { "Invalid profile avatar" }
                    } else {
                        readPreferences(name, bytes)
                    }
                    require(entries.put(if (avatar) CP_AVATAR_ENTRY else name, bytes) == null)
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

    private fun writeArchive(output: OutputStream, entries: Map<String, ByteArray>) {
        // The caller owns the stream, including the AtomicFile commit on import.
        val wrapper = object : java.io.FilterOutputStream(output) {
            override fun close() = flush()
        }
        ZipOutputStream(wrapper).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(if (name == CP_AVATAR_ENTRY) name else "shared_prefs/$name.xml"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
