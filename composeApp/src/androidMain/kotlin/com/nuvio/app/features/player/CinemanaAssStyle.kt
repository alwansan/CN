package com.nuvio.app.features.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.nuvio.tv.libass.AssRender
import com.nuvio.tv.libass.AssTrack
import com.nuvio.tv.libass.media.AssHandler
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
                style.appearance.lineSpacing * style.fontSizeSp.coerceAtMost(2_000) / 50.0,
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
        linePosition: Double, lineSpacing: Double, box: Boolean,
    ): Boolean
}
