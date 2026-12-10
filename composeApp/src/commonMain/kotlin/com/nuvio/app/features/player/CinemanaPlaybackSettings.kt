package com.nuvio.app.features.player

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.streams.StreamItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val CINEMANA_QUALITY_HEIGHTS = listOf(240, 360, 480, 720, 1080, 2160)
internal const val CINEMANA_DEFAULT_HEIGHT = 240

@Serializable
data class CinemanaPlaybackSettings(
    val autoQuality: Boolean = true,
    val lastHeight: Int = CINEMANA_DEFAULT_HEIGHT,
    val fixedQuality: Boolean = false,
    val fixedHeight: Int = CINEMANA_DEFAULT_HEIGHT,
    val customizeGestures: Boolean = true,
    val volumeGesture: Boolean = false,
    val brightnessGesture: Boolean = false,
    val sideDoubleTap: Boolean = true,
    val centerDoubleTap: Boolean = true,
    val hideControlsOnDoubleTap: Boolean = true,
    val seekSeconds: Int = 5,
    val horizontalSeek: Boolean = true,
    val horizontalSeekSeconds: Int? = 60,
    val seekThumbnails: Boolean = true,
    val seekThumbnailSizePercent: Int = 100,
    val fastSeek: Boolean = false,
    val showAudio: Boolean = false,
    val showPrevious: Boolean = true,
    val showNext: Boolean = true,
    val centerEpisodeButtons: Boolean = true,
    val previousRewindSeconds: Int = 15,
    val immediateNext: Boolean = true,
    val showMultiSkip: Boolean = true,
    val multiSkipSeconds: Int = 85,
    val providerSkip: Boolean = true,
    val smartSubtitles: Boolean = true,
    val autoSubtitles: Boolean = true,
    val rememberSubtitles: Boolean = true,
    val rememberedSubtitle: String? = null,
    val subtitlePanelOnRight: Boolean = true,
    val subtitlePanelTransparency: Int = 30,
    val subtitlePanelWidthPercent: Int = 52,
    val unrestrictedSubtitleValues: Boolean = false,
    val overrideAssDialogueStyle: Boolean = false,
    val collapsedControlCount: Int = 5,
    val cinemanaPlayerLayout: Boolean = false,
    val controlOrder: List<String> = defaultCinemanaControlOrder,
    // Legacy saved layouts used topControls for the buttons the owner now wants in the overflow.
    val topControls: Set<String> = emptySet(),
    val hiddenControls: Set<String> = emptySet(),
) {
    internal val automaticHeight: Int
        get() = if (fixedQuality) fixedHeight else lastHeight

    internal fun normalized() = copy(
        lastHeight = lastHeight.takeIf { it in 1..8640 } ?: CINEMANA_DEFAULT_HEIGHT,
        fixedHeight = fixedHeight.takeIf { it in CINEMANA_QUALITY_HEIGHTS } ?: CINEMANA_DEFAULT_HEIGHT,
        seekSeconds = seekSeconds.coerceIn(2, 120),
        horizontalSeekSeconds = horizontalSeekSeconds?.coerceIn(10, 240),
        seekThumbnailSizePercent = seekThumbnailSizePercent.coerceIn(50, 200),
        previousRewindSeconds = previousRewindSeconds.coerceIn(0, 120),
        multiSkipSeconds = multiSkipSeconds.coerceIn(1, 300),
        subtitlePanelTransparency = subtitlePanelTransparency.coerceIn(0, 100),
        subtitlePanelWidthPercent = subtitlePanelWidthPercent.coerceIn(5, 100),
        collapsedControlCount = collapsedControlCount.coerceIn(0, 24),
        controlOrder = (controlOrder + defaultCinemanaControlOrder).distinct(),
        topControls = emptySet(),
    )

    internal companion object {
        // Keep saved settings explicit so a future default change does not replace a user's choice.
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun decode(raw: String?): CinemanaPlaybackSettings =
            raw?.let { runCatching { json.decodeFromString<CinemanaPlaybackSettings>(it).normalized() }.getOrNull() }
                ?: CinemanaPlaybackSettings()

        fun encode(settings: CinemanaPlaybackSettings): String = json.encodeToString(settings)
    }
}

private val defaultCinemanaControlOrder = listOf(
    "previous", "next", "srt", "episodes", "sources", "subtitlePreview", "speed",
    "seek", "multiSkip", "aspect", "external", "info", "audio", "subtitles",
    "chapters", "video", "submit", "back", "lock", "party", "engine", "edit",
)

/** Prefer the highest available height at or below the target. If none are lower,
 * use the lowest available height; streams with no height are a last resort. */
internal fun List<StreamItem>.cinemanaQualityOrder(targetHeight: Int): List<StreamItem> =
    filter { it.addonId == CINEMANA_STREAM_ADDON_ID && it.playableDirectUrl != null }
        .sortedWith(compareBy<StreamItem> { stream ->
            when {
                stream.cinemanaHeight == null -> 2
                stream.cinemanaHeight <= targetHeight -> 0
                else -> 1
            }
        }.thenBy { stream ->
            val height = stream.cinemanaHeight ?: 0
            if (height <= targetHeight) -height else height
        })
