package com.nuvio.app.features.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.core.storage.readBounded
import com.nuvio.app.features.localaccount.CinemanaAccount
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal actual fun CinemanaAccountAvatar(version: Long, modifier: Modifier) {
    val context = LocalContext.current
    val model = remember(context, version) {
        val avatar = LocalProfileFiles.cpAvatarFile(context)
        if (avatar.isFile) {
            ImageRequest.Builder(context).data(avatar)
                .memoryCacheKey("cn-local-avatar-$version-${avatar.lastModified()}").build()
        } else "file:///android_asset/cn-avatars/fox.svg"
    }
    AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.clip(CircleShape))
}

@Composable
internal actual fun CinemanaAvatarSettings(isTablet: Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val avatar = LocalProfileFiles.cpAvatarFile(context)
    val account by CinemanaAccount.changes.collectAsState()
    val hasAvatar = remember(account.avatarVersion) { avatar.isFile }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            failed = withContext(Dispatchers.IO) {
                runCatching {
                    val data = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBounded(24 * 1024 * 1024) }
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, options)
                    require(options.outWidth > 0 && options.outHeight > 0)
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    val bitmap = checkNotNull(BitmapFactory.decodeByteArray(data, 0, data.size, options))
                    try {
                        val jpg = ByteArrayOutputStream().use {
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
                            it.toByteArray()
                        }
                        LocalProfileFiles.setCinemanaAvatar(context, jpg)
                    } finally {
                        bitmap.recycle()
                    }
                }.isFailure
            }
            if (!failed) CinemanaAccount.avatarChanged()
            busy = false
        }
    }
    SettingsNavigationRow(
        title = stringResource(Res.string.cn_account_change_photo),
        description = null, enabled = !busy, isTablet = isTablet, onClick = { picker.launch("image/*") },
    )
    if (hasAvatar) {
        SettingsNavigationRow(
            title = stringResource(Res.string.cn_account_remove_photo),
            description = null, enabled = !busy, isTablet = isTablet,
            onClick = {
                LocalProfileFiles.removeCinemanaAvatar(context)
                CinemanaAccount.avatarChanged()
            },
        )
    }
    if (failed) Text(stringResource(Res.string.cn_account_photo_error), color = MaterialTheme.colorScheme.error)
}

@Composable
internal actual fun rememberCinemanaReleaseAlertsPermission(): () -> Unit {
    val scope = rememberCoroutineScope()
    return { scope.launch { EpisodeReleaseNotificationPlatform.requestAuthorization() }; Unit }
}

internal actual fun cinemanaReleaseElapsed(date: String): String? = runCatching {
    val instant = runCatching { java.time.Instant.parse(date).toEpochMilli() }.getOrElse {
        LocalDate.parse(date.take(10)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    DateUtils.getRelativeTimeSpanString(instant, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}.getOrNull()

internal actual fun cinemanaAccountDate(epochMs: Long): String? = epochMs.takeIf { it >= 946684800000L }
    ?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)) }
