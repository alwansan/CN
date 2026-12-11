package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal const val MaxSubtitleFontBytes = 10 * 1024 * 1024

@Serializable
internal data class SubtitleFont(val id: String, val name: String)

internal object SubtitleFonts {
    fun installed(): List<SubtitleFont> = runCatching {
        val bytes = SubtitleFontStorage.read("fonts.json") ?: return emptyList()
        Json.decodeFromString<List<SubtitleFont>>(bytes.decodeToString()).filter {
            it.id.matches(Regex("custom-[a-f0-9-]{36}"))
        }
    }.getOrDefault(emptyList())

    @OptIn(ExperimentalUuidApi::class)
    fun import(name: String, bytes: ByteArray): SubtitleFont {
        require(isSupportedSubtitleFont(name, bytes))
        val fonts = installed()
        fonts.firstOrNull { SubtitleFontStorage.read(it.id)?.contentEquals(bytes) == true }?.let { return it }
        val font = SubtitleFont("custom-${Uuid.random()}", name.substringBeforeLast('.').take(80))
        SubtitleFontStorage.write(font.id, bytes)
        try {
            requireNotNull(SubtitleFontStorage.fontFamily(font.id))
            SubtitleFontStorage.write("fonts.json", Json.encodeToString(fonts + font).encodeToByteArray())
        } catch (error: Exception) {
            SubtitleFontStorage.remove(font.id)
            throw error
        }
        return font
    }

    fun remove(id: String) {
        SubtitleFontStorage.write("fonts.json", Json.encodeToString(installed().filterNot { it.id == id }).encodeToByteArray())
        SubtitleFontStorage.remove(id)
    }
}

internal fun isSupportedSubtitleFont(name: String, bytes: ByteArray): Boolean {
    if (name.substringAfterLast('.', "").lowercase() !in setOf("ttf", "otf")) return false
    if (bytes.size !in 12..MaxSubtitleFontBytes) return false
    val signature = bytes.take(4).map { it.toInt() and 255 }
    if (signature != listOf(0, 1, 0, 0) && bytes.decodeToString(0, 4) != "OTTO") return false
    fun uint16(offset: Int) = ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    fun uint32(offset: Int): Long = (0..3).fold(0L) { value, i -> (value shl 8) or (bytes[offset + i].toLong() and 255) }
    val tables = uint16(4)
    if (tables == 0 || 12L + tables * 16L > bytes.size) return false
    return (0 until tables).all { index ->
        val offset = 12 + index * 16
        val start = uint32(offset + 8)
        val length = uint32(offset + 12)
        start <= bytes.size && length <= bytes.size - start
    }
}

@Composable
internal fun rememberSubtitleFontFamily(id: String): FontFamily {
    val family = produceState<FontFamily>(FontFamily.SansSerif, id) {
        value = withContext(Dispatchers.Default) {
            when (id) {
                "serif" -> FontFamily.Serif
                "mono" -> FontFamily.Monospace
                "default" -> SubtitleFontStorage.defaultFamily()
                "sans" -> FontFamily.SansSerif
                else -> runCatching { SubtitleFontStorage.fontFamily(id) }.getOrNull() ?: SubtitleFontStorage.defaultFamily()
            }
        }
    }
    return family.value
}

internal expect object SubtitleFontStorage {
    fun defaultFamily(): FontFamily
    fun read(name: String): ByteArray?
    fun write(name: String, bytes: ByteArray)
    fun remove(name: String)
    fun fontFamily(id: String): FontFamily?
    fun mpvFontDirectory(id: String): String?
}

internal data class AssDialogueFont(val family: String = "sans-serif", val data: ByteArray? = null)

internal data class MpvSubtitleFont(val family: String, val directory: String = "")

internal fun loadMpvSubtitleFont(id: String): MpvSubtitleFont {
    val font = loadAssDialogueFont(id)
    if (font.data == null) return MpvSubtitleFont(font.family)
    val directory = runCatching { SubtitleFontStorage.mpvFontDirectory(id) }.getOrNull()
    return if (directory != null) MpvSubtitleFont(font.family, directory) else MpvSubtitleFont("sans-serif")
}

internal fun loadAssDialogueFont(id: String): AssDialogueFont = when (id) {
    "mono" -> AssDialogueFont("monospace")
    "serif" -> AssDialogueFont("serif")
    "default", "sans" -> AssDialogueFont()
    else -> runCatching {
        val data = requireNotNull(SubtitleFontStorage.read(id))
        AssDialogueFont(requireNotNull(openTypeSubtitleFaceName(data)), data)
    }.getOrDefault(AssDialogueFont())
}

/** Resolve the name libass matches for this face's outline format. */
internal fun openTypeSubtitleFaceName(bytes: ByteArray): String? {
    if (!isSupportedSubtitleFont("font.ttf", bytes)) return null
    val postScriptOutlines = bytes.decodeToString(0, 4) == "OTTO"
    fun unsignedShort(offset: Int): Int =
        ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    fun int(offset: Int): Int = (unsignedShort(offset) shl 16) or unsignedShort(offset + 2)
    val table = (0 until unsignedShort(4)).asSequence().map { 12 + it * 16 }.firstOrNull {
        int(it) == 0x6e616d65 // "name"
    } ?: return null
    val start = int(table + 8)
    val end = start + int(table + 12)
    if (end - start < 6) return null
    val count = unsignedShort(start + 2)
    val dataStart = start + unsignedShort(start + 4)
    if (start + 6 + count * 12 > end) return null
    var bestName: String? = null
    var bestPriority = 0
    for (record in 0 until count) {
        val offset = start + 6 + record * 12
        val platform = unsignedShort(offset)
        val encoding = unsignedShort(offset + 2)
        val name = unsignedShort(offset + 6)
        val windows = platform == 3 && (encoding == 0 || encoding == 1 || encoding == 10)
        val unicode = platform == 0 || windows
        val roman = platform == 1 && encoding == 0
        if (!unicode && !roman) continue
        // Libass indexes Microsoft full and legacy family names. For a TrueType face it
        // matches the full name (“STC Bold”), even when the PostScript name is different.
        // OpenType with CFF outlines instead matches by PostScript name.
        val namePriority = when {
            name == 6 && postScriptOutlines -> 7
            name == 4 && windows && !postScriptOutlines -> 6
            name == 1 && windows -> 5
            name == 21 -> 4 // WWS family, eligible for FreeType's family fallback
            name == 16 -> 3 // Typographic family, only useful without a Microsoft legacy family
            name == 1 -> 2
            name == 4 || name == 6 -> 1
            else -> continue
        }
        val priority = namePriority * 4 + when {
            windows && unsignedShort(offset + 4) == 0x0409 -> 3
            windows -> 2
            unicode -> 1
            else -> 0
        }
        if (priority <= bestPriority) continue
        val textStart = dataStart + unsignedShort(offset + 10)
        val length = unsignedShort(offset + 8)
        if (length == 0 || textStart + length > end) continue
        val text = if (unicode) {
            if (length % 2 != 0) continue
            CharArray(length / 2) { unsignedShort(textStart + it * 2).toChar() }.concatToString()
        } else {
            // PostScript names are ASCII, including in Macintosh records.
            if ((textStart until textStart + length).any { bytes[it] !in 32..126 }) continue
            bytes.decodeToString(textStart, textStart + length)
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) continue
        bestName = trimmed
        bestPriority = priority
    }
    return bestName
}

@Composable
internal expect fun rememberSubtitleFontImporter(onResult: (Result<SubtitleFont>) -> Unit): () -> Unit
