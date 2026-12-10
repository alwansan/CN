package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.features.player.CINEMANA_QUALITY_HEIGHTS
import com.nuvio.app.features.player.CinemanaPlaybackSettings
import com.nuvio.app.features.player.PlayerSettingsRepository
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaQualitySettings(isTablet: Boolean, settings: CinemanaPlaybackSettings) {
    var showHeights by remember { mutableStateOf(false) }
    SettingsSection(title = stringResource(Res.string.cn_quality_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsSwitchRow(
                title = stringResource(Res.string.cn_quality_auto),
                description = stringResource(Res.string.cn_quality_current, settings.lastHeight),
                checked = settings.autoQuality,
                isTablet = isTablet,
                onCheckedChange = { enabled -> PlayerSettingsRepository.updateCinemana { it.copy(autoQuality = enabled) } },
            )
            if (settings.autoQuality) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.cn_quality_fixed),
                    description = stringResource(Res.string.cn_quality_fixed_description),
                    checked = settings.fixedQuality,
                    isTablet = isTablet,
                    onCheckedChange = { enabled -> PlayerSettingsRepository.updateCinemana { it.copy(fixedQuality = enabled) } },
                )
                if (settings.fixedQuality) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.cn_quality_height),
                        description = stringResource(Res.string.cn_video_height, settings.fixedHeight),
                        isTablet = isTablet,
                        onClick = { showHeights = true },
                    )
                }
            }
        }
    }
    if (showHeights) {
        DialogSurface(onDismissRequest = { showHeights = false }, title = stringResource(Res.string.cn_quality_height)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CINEMANA_QUALITY_HEIGHTS.forEach { height ->
                    DialogOption(
                        text = stringResource(Res.string.cn_video_height, height),
                        selected = height == settings.fixedHeight,
                        onClick = {
                            PlayerSettingsRepository.updateCinemana { it.copy(fixedHeight = height) }
                            showHeights = false
                        },
                    )
                }
            }
        }
    }
}
