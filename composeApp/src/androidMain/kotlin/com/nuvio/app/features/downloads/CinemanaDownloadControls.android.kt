package com.nuvio.app.features.downloads

import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.SettingsChipRow
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsSection
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cn_download_controls
import nuvio.composeapp.generated.resources.cn_download_video_limit
import nuvio.composeapp.generated.resources.cn_download_video_limit_description
import nuvio.composeapp.generated.resources.cn_download_mkv_limit
import nuvio.composeapp.generated.resources.cn_download_mkv_limit_description
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun CinemanaDownloadControls() {
    if (!AndroidRustTransfer.available) return
    val limits by CinemanaDownloadLimits.values.collectAsStateWithLifecycle()
    SettingsSection(title = stringResource(Res.string.cn_download_controls), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsChipRow(
                title = stringResource(Res.string.cn_download_video_limit),
                description = stringResource(Res.string.cn_download_video_limit_description),
                isTablet = false,
            ) {
                for (number in 1..6) {
                    FilterChip(
                        selected = limits.video == number,
                        onClick = { CinemanaDownloadLimits.update(video = number) },
                        label = { Text(number.toString()) },
                    )
                }
            }
            SettingsGroupDivider(isTablet = false)
            SettingsChipRow(
                title = stringResource(Res.string.cn_download_mkv_limit),
                description = stringResource(Res.string.cn_download_mkv_limit_description),
                isTablet = false,
            ) {
                for (number in 1..4) {
                    FilterChip(
                        selected = limits.mkv == number,
                        onClick = { CinemanaDownloadLimits.update(mkv = number) },
                        label = { Text(number.toString()) },
                    )
                }
            }
        }
    }
}
