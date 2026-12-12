package com.nuvio.app.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.core.storage.LocalProfileFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cn_local_files_error
import nuvio.composeapp.generated.resources.cn_local_files_export
import nuvio.composeapp.generated.resources.cn_local_files_exported
import nuvio.composeapp.generated.resources.cn_local_files_import
import nuvio.composeapp.generated.resources.cn_local_files_imported
import nuvio.composeapp.generated.resources.cn_local_files_title
import nuvio.composeapp.generated.resources.cn_profile_folder_backup
import nuvio.composeapp.generated.resources.cn_profile_folder_backup_description
import nuvio.composeapp.generated.resources.cn_profile_folder_restore
import nuvio.composeapp.generated.resources.cn_profile_folder_restore_description
import nuvio.composeapp.generated.resources.cn_profile_folder_saved
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal actual fun LocalAccountFilesSettings(isTablet: Boolean) {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<StringResource?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            result = withContext(Dispatchers.IO) {
                runCatching { LocalProfileFiles.export(context, uri) }
                    .fold({ Res.string.cn_local_files_exported }, { Res.string.cn_local_files_error })
            }
            busy = false
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            result = withContext(Dispatchers.IO) {
                runCatching { LocalProfileFolder.importFile(context, uri) }
                    .fold({ Res.string.cn_local_files_imported }, { Res.string.cn_local_files_error })
            }
            busy = false
            if (result == Res.string.cn_local_files_imported) activity?.recreate()
        }
    }

    fun syncFolder(uri: android.net.Uri, restore: Boolean) {
        scope.launch {
            busy = true
            result = withContext(Dispatchers.IO) {
                runCatching { LocalProfileFolder.attach(context, uri, restore) }.fold(
                    onSuccess = { if (restore) Res.string.cn_local_files_imported else Res.string.cn_profile_folder_saved },
                    onFailure = { Res.string.cn_local_files_error },
                )
            }
            busy = false
            if (restore && result == Res.string.cn_local_files_imported) activity?.recreate()
        }
    }
    var restoreFolder by rememberSaveable { mutableStateOf(false) }
    val selectFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) syncFolder(uri, restoreFolder)
    }
    fun syncDefault(restore: Boolean) {
        if (CinemanaStorage.allowed(context)) syncFolder(CinemanaStorage.location, restore)
        else {
            restoreFolder = restore
            selectFolder.launch(null)
        }
    }

    SettingsSection(title = stringResource(Res.string.cn_local_files_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_local_files_export),
                description = null,
                enabled = !busy,
                isTablet = isTablet,
                onClick = {
                    val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT))
                    export.launch("Cinemana-account-$timestamp.zip")
                },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_local_files_import),
                description = null,
                enabled = !busy,
                isTablet = isTablet,
                onClick = { importFile.launch(arrayOf("*/*")) },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_profile_folder_backup),
                description = stringResource(Res.string.cn_profile_folder_backup_description),
                enabled = !busy,
                isTablet = isTablet,
                onClick = { syncDefault(restore = false) },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.cn_profile_folder_restore),
                description = stringResource(Res.string.cn_profile_folder_restore_description),
                enabled = !busy,
                isTablet = isTablet,
                onClick = { syncDefault(restore = true) },
            )
        }
        result?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
    }
}
