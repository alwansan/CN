package com.nuvio.app.features.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import com.nuvio.app.core.storage.CinemanaStorage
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.SettingsChipRow
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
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
import nuvio.composeapp.generated.resources.cn_download_network_auto
import nuvio.composeapp.generated.resources.cn_download_network_auto_description
import nuvio.composeapp.generated.resources.cn_download_network_video_rate
import nuvio.composeapp.generated.resources.cn_download_network_video_rate_description
import nuvio.composeapp.generated.resources.cn_download_network_no_limit
import nuvio.composeapp.generated.resources.cn_download_network_mib_rate
import nuvio.composeapp.generated.resources.cn_download_network_metadata_limit
import nuvio.composeapp.generated.resources.cn_download_network_metadata_limit_description
import nuvio.composeapp.generated.resources.cn_download_network_share
import nuvio.composeapp.generated.resources.cn_download_network_share_description
import nuvio.composeapp.generated.resources.cn_download_network_share_value
import nuvio.composeapp.generated.resources.cn_download_network_full_speed
import nuvio.composeapp.generated.resources.cn_download_network_full_speed_description
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.cn_download_battery_title
import nuvio.composeapp.generated.resources.cn_download_battery_message
import nuvio.composeapp.generated.resources.cn_download_order_batch
import nuvio.composeapp.generated.resources.cn_download_order_batch_description

@Composable
internal actual fun CinemanaDownloadControls() {
    val context = LocalContext.current.applicationContext
    val direct = remember(context) { CinemanaStorage.supportsDirectAccess(context) }
    var directAllowed by remember { mutableStateOf(CinemanaStorage.allowed(context)) }
    val requestStorage = rememberCinemanaStorageRequest()
    val chooseFolder = rememberCinemanaFolderPicker()
    val limits by CinemanaDownloadLimits.values.collectAsStateWithLifecycle()
    val requestPower = rememberCinemanaPowerAccess()
    SettingsSection(title = stringResource(Res.string.cn_download_controls), isTablet = false) {
        SettingsGroup(isTablet = false) {
            if (requestPower != null && !CinemanaDownloadPower.allowed(context)) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.cn_download_battery_title),
                    description = stringResource(Res.string.cn_download_battery_message),
                    isTablet = false,
                    onClick = { requestPower {} },
                )
                SettingsGroupDivider(isTablet = false)
            }
            if (direct) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.cn_storage_allow),
                    description = stringResource(Res.string.cn_storage_message),
                    isTablet = false,
                    onClick = { requestStorage { directAllowed = true } },
                )
            }
            if (!directAllowed) {
                if (direct) SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.cn_download_pick_folder),
                    description = stringResource(Res.string.cn_download_pick_folder_description),
                    isTablet = false,
                    onClick = { chooseFolder {} },
                )
            }
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.cn_download_order_batch),
                description = stringResource(Res.string.cn_download_order_batch_description),
                checked = limits.orderBatchEpisodes,
                isTablet = false,
                onCheckedChange = { CinemanaDownloadLimits.update(orderBatchEpisodes = it) },
            )
            if (!AndroidRustTransfer.available) return@SettingsGroup
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.cn_download_network_auto),
                description = stringResource(Res.string.cn_download_network_auto_description),
                checked = limits.automatic,
                isTablet = false,
                onCheckedChange = { CinemanaDownloadLimits.update(automatic = it) },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsChipRow(
                title = stringResource(Res.string.cn_download_network_share),
                description = stringResource(Res.string.cn_download_network_share_description),
                isTablet = false,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Text(stringResource(
                        Res.string.cn_download_network_share_value,
                        if (limits.fullDownloadSpeed) 100 else limits.downloadShare,
                    ))
                    Slider(
                        value = if (limits.fullDownloadSpeed) 100f else limits.downloadShare.toFloat(),
                        onValueChange = { CinemanaDownloadLimits.update(downloadShare = (it / 5f).roundToInt() * 5) },
                        enabled = limits.automatic && !limits.fullDownloadSpeed,
                        valueRange = 0f..100f,
                        steps = 19,
                    )
                }
            }
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.cn_download_network_full_speed),
                description = stringResource(Res.string.cn_download_network_full_speed_description),
                checked = limits.fullDownloadSpeed,
                isTablet = false,
                onCheckedChange = { CinemanaDownloadLimits.update(fullDownloadSpeed = it) },
            )
            if (!limits.automatic && !limits.fullDownloadSpeed) {
                SettingsGroupDivider(isTablet = false)
                SettingsChipRow(
                    title = stringResource(Res.string.cn_download_network_video_rate),
                    description = stringResource(Res.string.cn_download_network_video_rate_description),
                    isTablet = false,
                ) {
                    for (rate in listOf(0, 1, 2, 5, 10, 20, 50)) {
                        FilterChip(
                            selected = limits.videoMiB == rate,
                            onClick = { CinemanaDownloadLimits.update(videoMiB = rate) },
                            label = {
                                val label = if (rate == 0) stringResource(Res.string.cn_download_network_no_limit)
                                else stringResource(Res.string.cn_download_network_mib_rate, rate)
                                Text(label)
                            },
                        )
                    }
                }
                SettingsGroupDivider(isTablet = false)
                SettingsChipRow(
                    title = stringResource(Res.string.cn_download_network_metadata_limit),
                    description = stringResource(Res.string.cn_download_network_metadata_limit_description),
                    isTablet = false,
                ) {
                    for (number in listOf(4, 12, 25, 50, 75, 100)) {
                        FilterChip(
                            selected = limits.metadata == number,
                            onClick = { CinemanaDownloadLimits.update(metadata = number) },
                            label = { Text(number.toString()) },
                        )
                    }
                }
            }
            SettingsGroupDivider(isTablet = false)
            SettingsChipRow(
                title = stringResource(Res.string.cn_download_video_limit),
                description = stringResource(Res.string.cn_download_video_limit_description),
                isTablet = false,
            ) {
                for (number in 1..6) {
                    FilterChip(
                        selected = limits.video == number,
                        onClick = {
                            CinemanaDownloadLimits.update(video = number)
                            DownloadsPlatformDownloader.scheduler(context).scheduleOrderedTransfers()
                        },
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
    val requestStorage = rememberCinemanaStorageRequest()
    val direct = remember(context) { CinemanaStorage.supportsDirectAccess(context) }
    val scope = rememberCoroutineScope()
    val requestPower = rememberCinemanaPowerAccess()
    return { onGranted ->
        val allowed = if (direct) CinemanaStorage.allowed(context) else CinemanaMediaLibrary.storage(context) != null
        val begin: () -> Unit = {
            scope.launch {
                DownloadsLiveStatusPlatform.requestPermission()
                onGranted()
            }
        }
        val storage: () -> Unit = { if (allowed) begin() else requestStorage(begin) }
        if (requestPower != null) requestPower(storage) else storage()
    }
}

/** Android 11+ grants the full APK access in Settings, like P11.1; other builds use a folder grant. */
@Composable
private fun rememberCinemanaStorageRequest(): (() -> Unit) -> Unit {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val direct = remember(context) { CinemanaStorage.supportsDirectAccess(context) }
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val pickFolder = rememberCinemanaFolderPicker()
    val failed = stringResource(Res.string.cn_download_folder_unavailable)
    fun prepare() {
        val onGranted = pending.value ?: return
        if (!CinemanaStorage.allowed(context)) {
            pending.value = null
            return
        }
        scope.launch {
            try {
                prepareCinemanaStorage(context, CinemanaStorage.location, { activity?.recreate() }, onGranted)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                NuvioToastController.show(failed)
            } finally {
                pending.value = null
            }
        }
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { prepare() }
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { prepare() }
    return request@{ onGranted ->
        if (!direct) {
            pickFolder(onGranted)
            return@request
        }
        if (pending.value != null) return@request
        pending.value = onGranted
        if (CinemanaStorage.allowed(context)) {
            prepare()
        } else {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        settings.launch(Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.fromParts("package", context.packageName, null),
                        ))
                    } catch (_: ActivityNotFoundException) {
                        settings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    legacy.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                }
            } catch (_: ActivityNotFoundException) {
                pending.value = null
                pickFolder(onGranted)
            }
        }
    }
}

private suspend fun prepareCinemanaStorage(
    context: android.content.Context,
    location: Uri,
    onRestored: () -> Unit,
    onGranted: () -> Unit,
) {
    CinemanaMediaLibrary.select(context, location)
    CinemanaDownloadDiagnostics.record(context, "storage_granted")
    val imported = withContext(Dispatchers.IO) { LocalProfileFolder.enableForDownloads(context, location) }
    if (imported) {
        onRestored()
        return
    }
    onGranted()
    // Folder refresh can hash large files. The user action need not wait for it.
    DownloadsPlatformDownloader.refreshCinemanaLibrary(context, verifyBytes = true, importCp = true)
}

@Composable
private fun rememberCinemanaFolderPicker(): (() -> Unit) -> Unit {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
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
                    prepareCinemanaStorage(context, uri, { activity?.recreate() }) {
                        NuvioToastController.show(selected)
                        onGranted?.invoke()
                    }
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

/** Optional first-run request; a skipped request can be retried when downloading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemanaStoragePrompt() {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences("cn_storage_prompt", 0) }
    val direct = remember(context) { CinemanaStorage.supportsDirectAccess(context) }
    val key = if (direct) "direct_access_intro_done" else "shown"
    var open by remember { mutableStateOf(false) }
    val requestStorage = rememberCinemanaStorageRequest()
    LaunchedEffect(context) {
        open = !CinemanaStorage.allowed(context) && !preferences.getBoolean(key, false)
    }
    if (!open) return
    fun close() {
        preferences.edit().putBoolean(key, true).apply()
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
            Text(stringResource(if (direct) Res.string.cn_storage_message else Res.string.cn_download_pick_folder_description))
            NuvioPrimaryButton(
                text = stringResource(Res.string.cn_storage_allow),
                onClick = {
                    close()
                    requestStorage {}
                },
            )
            TextButton(onClick = ::close) { Text(stringResource(Res.string.cn_storage_later)) }
        }
    }
}
