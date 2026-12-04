package com.nuvio.app.features.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.storage.LocalProfileFolder
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import nuvio.composeapp.generated.resources.cn_storage_title
import nuvio.composeapp.generated.resources.cn_storage_message
import nuvio.composeapp.generated.resources.cn_storage_allow
import nuvio.composeapp.generated.resources.cn_storage_later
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
    val chooseFolder = rememberCinemanaFolderPicker()
    val limits by CinemanaDownloadLimits.values.collectAsStateWithLifecycle()
    SettingsSection(title = stringResource(Res.string.cn_download_controls), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_download_pick_folder),
                description = stringResource(Res.string.cn_download_pick_folder_description),
                isTablet = false,
                onClick = { chooseFolder {} },
            )
            if (!AndroidRustTransfer.available) return@SettingsGroup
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
                    CinemanaDownloadDiagnostics.record(context, "storage_granted")
                    LocalProfileFolder.enableForDownloads(context, uri)
                    NuvioToastController.show(selected)
                    onGranted?.invoke()
                    // Folder refresh can hash large files. The user action need not wait for it.
                    DownloadsPlatformDownloader.refreshCinemanaLibrary(context, verifyBytes = true, importCp = true)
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

/** P11.1-style optional first-run prompt, using Android's scoped folder access. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemanaStoragePrompt() {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences("cn_storage_prompt", 0) }
    var open by remember { mutableStateOf(false) }
    val chooseFolder = rememberCinemanaFolderPicker()
    LaunchedEffect(context) {
        open = !preferences.getBoolean("shown", false) && CinemanaMediaLibrary.storage(context) == null
    }
    if (!open) return
    fun close() {
        preferences.edit().putBoolean("shown", true).apply()
        open = false
    }
    NuvioModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = nuvioSafeBottomPadding(12.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(Res.string.cn_storage_title))
            Text(stringResource(Res.string.cn_storage_message))
            NuvioPrimaryButton(
                text = stringResource(Res.string.cn_storage_allow),
                onClick = {
                    close()
                    chooseFolder {}
                },
            )
            TextButton(onClick = ::close) { Text(stringResource(Res.string.cn_storage_later)) }
        }
    }
}
