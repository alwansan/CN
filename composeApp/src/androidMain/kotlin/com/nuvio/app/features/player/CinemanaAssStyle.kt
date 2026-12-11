package com.nuvio.app.features.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.nuvio.tv.libass.AssRender
import com.nuvio.tv.libass.AssTrack
import com.nuvio.tv.libass.media.AssHandler
import java.nio.ByteBuffer
import java.util.WeakHashMap
import kotlin.concurrent.withLock

internal object CinemanaAssStyle {
    private val available by lazy { runCatching { System.loadLibrary("cn_ass_style") }.isSuccess }
    private val installedFonts = WeakHashMap<AssRender, MutableSet<String>>()

    fun apply(
        handler: AssHandler,
        render: AssRender,
        style: SubtitleStyleState,
        override: Boolean,
        font: AssDialogueFont,
    ): Boolean {
        if (render.released) return false
        return handler.ass.lock.withLock {
            if (render.released) return@withLock false
            if (available && override && font.data != null && synchronized(installedFonts) {
                    installedFonts.getOrPut(render) { mutableSetOf() }.add(font.family)
                }
            ) {
                handler.ass.addFont("${font.family}.ttf", font.data)
            }
            val shadow = style.appearance.shadowEnabled
            val box = style.backgroundColor.alpha > 0
            val background = if (box) style.backgroundColor else Color.Black.copy(alpha = style.appearance.shadowOpacity / 100f)
            val adjusted = available && applyNative(
                render,
                font.family,
                override,
                style.textColor.toAssColor(),
                style.outlineColor.toAssColor(),
                background.toAssColor(),
                style.bold,
                if (style.outlineEnabled) style.outlineWidth.toDouble() else 0.0,
                if (shadow) style.appearance.shadowSize.toDouble() else 0.0,
                (style.bottomOffset.toDouble() - SubtitleStyleState.DEFAULT.bottomOffset) / 10.0,
                box,
            )
            // Also invalidates any speculative atlas frame for the previous style.
            render.setFontScale(style.fontSizeSp.coerceAtMost(2_000) / SubtitleStyleState.DEFAULT.fontSizeSp.toFloat())
            adjusted
        }
    }

    fun currentText(handler: AssHandler, positionMs: Long, sidecarTrack: AssTrack? = null): String {
        if (!available || handler.render?.hasTrack != true) return ""
        val bytes = handler.ass.lock.withLock {
            val track = (sidecarTrack ?: handler.track)?.takeUnless { it.released } ?: return@withLock null
            currentTextNative(track.nativeAssTrack, positionMs)
        } ?: return ""
        return bytes.decodeToString().lineSequence().map { event ->
            PlayerSubtitleCueParser.assDialogueText(event.substringAfter('\t'), event.substringBefore('\t'))
        }
            .filter(String::isNotBlank).distinct().joinToString("\n")
    }

    private external fun currentTextNative(track: Long, positionMs: Long): ByteArray?

    private fun Color.toAssColor(): Int {
        val argb = toArgb()
        return (argb shl 8) or (255 - (argb ushr 24))
    }

    private external fun applyNative(
        render: AssRender, fontFamily: String, override: Boolean, text: Int, outline: Int,
        background: Int, bold: Boolean, borderWidth: Double, shadowSize: Double,
        linePosition: Double, box: Boolean,
    ): Boolean
}

internal data class AssDialogueFont(val family: String = "sans-serif", val data: ByteArray? = null)

internal fun loadAssDialogueFont(id: String): AssDialogueFont = when (id) {
    "mono" -> AssDialogueFont("monospace")
    "serif" -> AssDialogueFont("serif")
    "default", "sans" -> AssDialogueFont()
    else -> runCatching {
        val data = requireNotNull(SubtitleFontStorage.read(id))
        AssDialogueFont(openTypeFamily(data) ?: "sans-serif", data)
    }.getOrDefault(AssDialogueFont())
}

/** Resolve the family libass/FreeType will look up, rather than relying on a font's file name. */
private fun openTypeFamily(bytes: ByteArray): String? {
    val buffer = ByteBuffer.wrap(bytes)
    val tableCount = buffer.getShort(4).toInt() and 0xffff
    val table = (0 until tableCount).map { 12 + it * 16 }.firstOrNull {
        buffer.getInt(it) == 0x6e616d65 // "name"
    } ?: return null
    val start = buffer.getInt(table + 8)
    val end = start.toLong() + buffer.getInt(table + 12)
    if (start < 0 || end > bytes.size || start + 6L > end) return null
    fun unsignedShort(offset: Int) = buffer.getShort(offset).toInt() and 0xffff
    val count = unsignedShort(start + 2)
    val dataStart = start + unsignedShort(start + 4)
    if (start + 6L + count * 12 > end) return null
    var family: String? = null
    for (record in 0 until count) {
        val offset = start + 6 + record * 12
        val platform = unsignedShort(offset)
        val name = unsignedShort(offset + 6)
        if (name !in setOf(1, 16) || platform !in setOf(0, 3)) continue
        val textStart = dataStart + unsignedShort(offset + 10)
        val length = unsignedShort(offset + 8)
        if (textStart.toLong() + length > end || length == 0) continue
        val text = String(bytes, textStart, length, Charsets.UTF_16BE).trim()
        if (text.isEmpty()) continue
        if (name == 16) return text
        family = text
    }
    return family
}
