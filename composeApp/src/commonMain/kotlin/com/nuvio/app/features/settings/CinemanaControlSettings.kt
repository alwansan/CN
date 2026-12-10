package com.nuvio.app.features.settings

import androidx.compose.runtime.Composable
import com.nuvio.app.features.player.CinemanaPlaybackSettings
import com.nuvio.app.features.player.PlayerSettingsRepository
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaGestureSettings(isTablet: Boolean, settings: CinemanaPlaybackSettings, enabled: Boolean = true) {
    CinemanaSwitch(Res.string.cn_customize_gestures, settings.customizeGestures, isTablet, enabled) {
        copy(customizeGestures = it)
    }
    if (settings.customizeGestures) {
        CinemanaSwitch(Res.string.cn_gesture_volume, settings.volumeGesture, isTablet, enabled) { copy(volumeGesture = it) }
        CinemanaSwitch(Res.string.cn_gesture_brightness, settings.brightnessGesture, isTablet, enabled) { copy(brightnessGesture = it) }
        CinemanaSwitch(Res.string.cn_gesture_side, settings.sideDoubleTap, isTablet, enabled) { copy(sideDoubleTap = it) }
        CinemanaSwitch(Res.string.cn_gesture_center, settings.centerDoubleTap, isTablet, enabled) { copy(centerDoubleTap = it) }
        CinemanaSwitch(Res.string.cn_gesture_hide, settings.hideControlsOnDoubleTap, isTablet, enabled && settings.centerDoubleTap) {
            copy(hideControlsOnDoubleTap = it)
        }
    }
    CinemanaSeekSettings(isTablet, settings, enabled)
}

@Composable
internal fun CinemanaSeekSettings(isTablet: Boolean, settings: CinemanaPlaybackSettings, enabled: Boolean = true) {
    CinemanaSeconds(Res.string.cn_seek_seconds, settings.seekSeconds, 2..120, isTablet, enabled) { copy(seekSeconds = it) }
    CinemanaSwitch(Res.string.cn_seek_horizontal, settings.horizontalSeek, isTablet, enabled) { copy(horizontalSeek = it) }
    if (settings.horizontalSeek) {
        CinemanaSeconds(Res.string.cn_seek_sensitivity, settings.horizontalSeekSeconds ?: 60, 10..240, isTablet, enabled) {
            copy(horizontalSeekSeconds = it)
        }
        if (settings.horizontalSeekSeconds != null) {
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_seek_auto_sensitivity),
                description = null,
                isTablet = isTablet,
                enabled = enabled,
                onClick = { PlayerSettingsRepository.updateCinemana { it.copy(horizontalSeekSeconds = null) } },
            )
        }
    }
    CinemanaSwitch(Res.string.cn_seek_thumbnails, settings.seekThumbnails, isTablet, enabled) { copy(seekThumbnails = it) }
    CinemanaSwitch(Res.string.cn_seek_fast, settings.fastSeek, isTablet, enabled) { copy(fastSeek = it) }
}

@Composable
internal fun CinemanaControlSettings(isTablet: Boolean, settings: CinemanaPlaybackSettings) {
    SettingsSection(title = stringResource(Res.string.cn_controls_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            CinemanaSwitch(Res.string.cn_controls_audio, settings.showAudio, isTablet, divider = false) { copy(showAudio = it) }
            CinemanaSwitch(Res.string.cn_controls_previous, settings.showPrevious, isTablet) { copy(showPrevious = it) }
            CinemanaSwitch(Res.string.cn_controls_next, settings.showNext, isTablet) { copy(showNext = it) }
            CinemanaSwitch(Res.string.cn_controls_center, settings.centerEpisodeButtons, isTablet) { copy(centerEpisodeButtons = it) }
            CinemanaSeconds(Res.string.cn_previous_rewind, settings.previousRewindSeconds, 0..120, isTablet, settings.showPrevious) {
                copy(previousRewindSeconds = it)
            }
            CinemanaSwitch(Res.string.cn_next_immediate, settings.immediateNext, isTablet) { copy(immediateNext = it) }
            CinemanaSwitch(Res.string.cn_multi_skip_show, settings.showMultiSkip, isTablet) { copy(showMultiSkip = it) }
            if (settings.showMultiSkip) {
                CinemanaSeconds(Res.string.cn_multi_skip, settings.multiSkipSeconds, 1..300, isTablet) { copy(multiSkipSeconds = it) }
            }
        }
    }
}

@Composable
internal fun CinemanaSwitch(
    title: StringResource,
    checked: Boolean,
    isTablet: Boolean,
    enabled: Boolean = true,
    divider: Boolean = true,
    change: CinemanaPlaybackSettings.(Boolean) -> CinemanaPlaybackSettings,
) {
    if (divider) SettingsGroupDivider(isTablet = isTablet)
    SettingsSwitchRow(
        title = stringResource(title),
        checked = checked,
        enabled = enabled,
        isTablet = isTablet,
        onCheckedChange = { value -> PlayerSettingsRepository.updateCinemana { it.change(value) } },
    )
}

@Composable
internal fun CinemanaSeconds(
    title: StringResource,
    value: Int,
    range: IntRange,
    isTablet: Boolean,
    enabled: Boolean = true,
    change: CinemanaPlaybackSettings.(Int) -> CinemanaPlaybackSettings,
) {
    SettingsGroupDivider(isTablet = isTablet)
    SettingsSliderRow(
        title = stringResource(title),
        value = value,
        valueText = { stringResource(Res.string.settings_playback_timeout_seconds, it) },
        valueRange = range,
        step = 1,
        isTablet = isTablet,
        enabled = enabled,
        onValueChange = { value -> PlayerSettingsRepository.updateCinemana { it.change(value) } },
    )
}
