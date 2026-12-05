package com.nuvio.app.features.downloads

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.cinemana.builtinCinemanaAvailable
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal object CinemanaDownloadPower {
    private fun exempt(context: Context): Boolean = Build.VERSION.SDK_INT < 23 ||
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) != false

    fun allowed(context: Context): Boolean = !builtinCinemanaAvailable || (exempt(context) &&
        (Build.VERSION.SDK_INT < 28 || context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted != true))

    fun appDetails(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    fun settings(context: Context): Intent {
        if (exempt(context)) return appDetails(context)
        return Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.fromParts("package", context.packageName, null),
        )
    }
}

@Composable
internal actual fun rememberCinemanaPowerAccess(): ((() -> Unit) -> Unit)? {
    if (!builtinCinemanaAvailable) return null
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showPrompt by remember { mutableStateOf(false) }
    val required = stringResource(Res.string.cn_download_battery_message)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val proceed = pending
        pending = null
        if (CinemanaDownloadPower.allowed(context)) {
            DownloadsLiveStatusPlatform.clearBatteryReminder(context)
            proceed?.invoke()
        } else {
            DownloadsLiveStatusPlatform.requireBatterySettings(context)
            NuvioToastController.show(required)
        }
    }
    if (showPrompt) {
        NuvioStatusModal(
            title = stringResource(Res.string.cn_download_battery_title),
            message = required,
            isVisible = true,
            confirmText = stringResource(Res.string.cn_download_battery_open),
            dismissText = stringResource(Res.string.cn_storage_later),
            onConfirm = {
                showPrompt = false
                try {
                    launcher.launch(CinemanaDownloadPower.settings(context))
                } catch (_: ActivityNotFoundException) {
                    launcher.launch(CinemanaDownloadPower.appDetails(context))
                } catch (_: SecurityException) {
                    launcher.launch(CinemanaDownloadPower.appDetails(context))
                }
            },
            onDismiss = {
                pending = null
                showPrompt = false
            },
        )
    }
    return { proceed ->
        if (CinemanaDownloadPower.allowed(context)) {
            DownloadsLiveStatusPlatform.clearBatteryReminder(context)
            proceed()
        } else if (pending == null) {
            pending = proceed
            DownloadsLiveStatusPlatform.requireBatterySettings(context)
            showPrompt = true
        }
    }
}
