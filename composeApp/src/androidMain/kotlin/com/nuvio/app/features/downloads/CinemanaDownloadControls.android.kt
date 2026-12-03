package com.nuvio.app.features.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.settings.SettingsNavigationRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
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
import nuvio.composeapp.generated.resources.cn_download_pick_folder
import nuvio.composeapp.generated.resources.cn_download_pick_folder_description
import nuvio.composeapp.generated.resources.cn_download_folder_selected
import nuvio.composeapp.generated.resources.cn_download_folder_unavailable
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun CinemanaDownloadControls() {
    if (!AndroidRustTransfer.available) return
    val chooseFolder = rememberCinemanaFolderPicker()
    DownloadsPlatformDownloader.RestoreCinemanaDownloads()
    val limits by CinemanaDownloadLimits.values.collectAsStateWithLifecycle()
    SettingsSection(title = stringResource(Res.string.cn_download_controls), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_download_pick_folder),
                description = stringResource(Res.string.cn_download_pick_folder_description),
                isTablet = false,
                onClick = { chooseFolder {} },
            )
            SettingsGroupDivider(isTablet = false)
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

@Composable
internal actual fun rememberCinemanaDownloadAccess(): ((() -> Unit) -> Unit)? {
    if (!AndroidRustTransfer.available) return null
    val context = LocalContext.current.applicationContext
    val pickFolder = rememberCinemanaFolderPicker()
    return { onGranted ->
        if (CinemanaMediaLibrary.storage(context) != null) onGranted() else pickFolder(onGranted)
    }
}

@Composable
private fun rememberCinemanaFolderPicker(): (() -> Unit) -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val selected = stringResource(Res.string.cn_download_folder_selected)
    val failed = stringResource(Res.string.cn_download_folder_unavailable)
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val onGranted = pending.value
        if (uri == null) {
            pending.value = null
        } else {
            scope.launch {
                try {
                    CinemanaMediaLibrary.select(context, uri)
                    DownloadsPlatformDownloader.refreshCinemanaLibrary(context, verifyBytes = true)
                    NuvioToastController.show(selected)
                    onGranted?.invoke()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    NuvioToastController.show(failed)
                } finally {
                    pending.value = null
                }
            }
        }
    }
    return { onGranted ->
        if (pending.value == null) {
            pending.value = onGranted
            try {
                chooser.launch(null)
            } catch (_: android.content.ActivityNotFoundException) {
                pending.value = null
                NuvioToastController.show(failed)
            }
        }
    }
}
