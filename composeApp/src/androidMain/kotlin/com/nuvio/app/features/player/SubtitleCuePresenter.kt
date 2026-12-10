@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.text.SpannableStringBuilder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.text.Cue

internal class SubtitleCuePresenter(
    private val smartSubtitles: () -> Boolean = { false },
    private val style: () -> SubtitleStyleState,
) {
    var text by mutableStateOf("")
        private set
    private var cues = emptyList<Cue>()
    private var canStyle = true
    val currentText: String
        get() = cues.mapNotNull { it.text?.toString() }.joinToString("\n")

    fun present(cues: List<Cue>, canStyle: Boolean = this.canStyle): List<Cue> {
        this.cues = cues
        this.canStyle = canStyle
        return refresh()
    }

    fun refresh(): List<Cue> {
        if (!canStyle || !style().usesStyledOverlay) {
            text = ""
            return if (smartSubtitles()) stackOverlappingDialogue(cues) else cues
        }
        text = currentText
        return cues.filter { it.text == null }
    }
}

/** Group dialogue with the same unpositioned anchor; leave ASS sign placement and bitmap cues alone. */
internal fun stackOverlappingDialogue(cues: List<Cue>): List<Cue> {
    val dialogue = cues.filter { it.text != null && it.line == Cue.DIMEN_UNSET && it.position == Cue.DIMEN_UNSET }
    if (dialogue.size < 2) return cues
    val combined = SpannableStringBuilder()
    for (cue in dialogue) {
        if (combined.isNotEmpty()) combined.append('\n')
        combined.append(cue.text)
    }
    return cues.filterNot { it in dialogue } + dialogue.first().buildUpon().setText(combined).build()
}
