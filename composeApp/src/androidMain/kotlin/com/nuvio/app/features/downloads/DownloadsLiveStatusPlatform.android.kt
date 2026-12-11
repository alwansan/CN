package com.nuvio.app.features.downloads

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.nuvio.app.R
import com.nuvio.app.core.deeplink.buildDownloadsDeepLinkUrl
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.settings.AppIconPlatform
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal actual object DownloadsLiveStatusPlatform {
    private const val CHANNEL = "downloads_live_status"
    private const val ACTIVE = 841101
    private const val COMPLETED = 841102
    private const val BATTERY = 841103
    private const val MAX_LINES = 5
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val finished = ConcurrentHashMap<String, CompletedNotice>()
    private val samples = mutableMapOf<String, Sample>()
    private val permissionRequest = Mutex()
    private var requestedByDownload = false
    private var activeRender: List<Any>? = null
    private var completedRender: List<String> = emptyList()
    @Volatile private var appContext: Context? = null

    @Synchronized
    fun initialize(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        scope.launch {
            ensureChannel(app)
            val manager = app.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                manager.activeNotifications.filter { notification ->
                    notification.notification.channelId == CHANNEL && notification.id !in listOf(ACTIVE, COMPLETED, BATTERY)
                }.forEach { manager.cancel(it.id) }
            }
            for (ignored in refreshes) {
                try {
                    render(app, manager)
                } catch (_: SecurityException) {
                    // Notification permission may be revoked while an update is rendering.
                    activeRender = null
                }
                delay(1_000)
                // A stalled transfer should eventually read 0 B/s, even if it has no progress callbacks.
                if (samples.values.any { it.rate > 0 }) refreshes.trySend(Unit)
            }
        }
        refreshes.trySend(Unit)
    }

    actual fun onItemsChanged(items: List<DownloadItem>) {
        refreshes.trySend(Unit)
    }

    internal fun notifyTransfer(item: DownloadItem) {
        if (item.isCinemanaTransfer && item.status == DownloadStatus.Completed &&
            !item.localFileUri.isNullOrBlank() && canPostNotifications()
        ) {
            finished[item.id] = CompletedNotice(item.id, title(item), item.updatedAtEpochMs)
        }
        refreshes.trySend(Unit)
    }

    internal fun removeNotification(downloadId: String) {
        finished.remove(downloadId)
        refreshes.trySend(Unit)
    }

    internal fun canPostNotifications(): Boolean {
        val context = appContext ?: return false
        return (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    internal fun refresh() {
        refreshes.trySend(Unit)
    }

    internal fun requireBatterySettings(context: Context) {
        initialize(context)
        if (!canPostNotifications()) return
        ensureChannel(context)
        val intent = CinemanaDownloadPower.settings(context)
        val target = if (intent.resolveActivity(context.packageManager) != null) intent else CinemanaDownloadPower.appDetails(context)
        val open = PendingIntent.getActivity(context, BATTERY, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = context.getString(R.string.cn_notice_battery_message)
        val alert = base(context, context.getString(R.string.cn_notice_battery_title), text)
            .addAction(0, context.getString(R.string.cn_notice_battery_settings), open)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java).notify(BATTERY, alert)
        }
    }

    internal fun clearBatteryReminder(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(BATTERY)
    }

    actual suspend fun requestDownloadPermission() = requestPermission()

    internal suspend fun requestPermission(atStartup: Boolean = false) = permissionRequest.withLock {
        val context = appContext ?: return@withLock
        if (Build.VERSION.SDK_INT < 33 || canPostNotifications()) return@withLock
        val prefs = context.getSharedPreferences("cn_download_notification_permission", Context.MODE_PRIVATE)
        if (atStartup) {
            if (prefs.getBoolean("startup_requested", false)) return@withLock
            prefs.edit().putBoolean("startup_requested", true).apply()
        } else {
            if (requestedByDownload) return@withLock
            requestedByDownload = true
        }
        EpisodeReleaseNotificationPlatform.requestAuthorization()
        refresh()
    }

    private fun render(context: Context, manager: NotificationManager) {
        if (!canPostNotifications()) {
            samples.clear()
            activeRender = null
            return
        }
        val active = DownloadsPlatformDownloader.managedTransfers().asSequence().map { it.item }
            .filter { it.isCinemanaTransfer && it.status == DownloadStatus.Downloading && !it.cinemanaQueued }.toList()
        val now = SystemClock.elapsedRealtime()
        samples.keys.retainAll(active.mapTo(hashSetOf()) { it.id })
        val ordered = active.sortedWith(
            compareByDescending<DownloadItem> { it.cinemanaConverting || it.downloadedBytes > 0L }
                .thenByDescending { it.updatedAtEpochMs },
        )
        val rates = ordered.associate { item ->
            val previous = samples[item.id]
            val sample = when {
                previous == null || item.cinemanaConverting || item.cinemanaRetrying -> Sample(item.downloadedBytes, now, 0)
                item.downloadedBytes > previous.bytes && now > previous.at -> {
                    Sample(item.downloadedBytes, now, (item.downloadedBytes - previous.bytes) * 1000 / (now - previous.at))
                }
                now - previous.at >= 3_500L -> previous.copy(rate = 0)
                else -> previous
            }
            samples[item.id] = sample
            item.id to sample.rate
        }
        if (ordered.isEmpty()) {
            manager.cancel(ACTIVE)
            activeRender = null
        } else {
            val totalsKnown = ordered.all { (it.totalBytes ?: 0) > 0 }
            val total = ordered.sumOf { it.totalBytes ?: 0 }
            val downloaded = ordered.sumOf { it.downloadedBytes }
            val progress = percent(downloaded, total)
            val speed = rates.values.sum()
            val summary = context.getString(R.string.cn_notice_summary, rate(context, speed), size(context, downloaded),
                if (totalsKnown) " / ${size(context, total)} · $progress%" else "")
            val bidi = BidiFormatter.getInstance(context.resources.configuration.locales[0])
            val rows = ordered.take(MAX_LINES).map { item ->
                val downloadedSize = size(context, item.downloadedBytes)
                val totalSize = item.totalBytes?.takeIf { it > 0L }?.let { " / ${size(context, it)}" }.orEmpty()
                if (ordered.size > 1) {
                    val itemTitle = if (item.seasonNumber != null && item.episodeNumber != null) {
                        bidi.unicodeWrap(title(item), TextDirectionHeuristicsCompat.LTR)
                    } else {
                        bidi.unicodeWrap(title(item))
                    }
                    val status = when {
                        item.cinemanaConverting -> " · ${context.getString(R.string.cn_notice_mkv)}"
                        item.cinemanaRetrying -> " · ${context.getString(R.string.cn_notice_waiting_to_resume)}"
                        else -> ""
                    }
                    val start = if (bidi.isRtlContext) "\u200F" else "\u200E"
                    return@map "$start${bidi.unicodeWrap(downloadedSize + totalSize)} — $itemTitle$status"
                }
                val detail = when {
                    item.cinemanaRetrying -> context.getString(R.string.cn_notice_retrying, downloadedSize)
                    item.cinemanaConverting -> context.getString(R.string.cn_notice_mkv)
                    else -> context.getString(R.string.cn_notice_summary, rate(context, rates.getValue(item.id)),
                        downloadedSize, item.totalBytes?.takeIf { it > 0L }?.let {
                            "$totalSize · ${percent(item.downloadedBytes, it)}%"
                        }.orEmpty())
                }
                detail
            }
            val title = if (ordered.size == 1) title(ordered.first())
            else context.getString(R.string.cn_notice_active, ordered.size)
            val rendered = listOf(title, summary, rows, progress, totalsKnown)
            if (activeRender != rendered) {
                manager.notify(ACTIVE, base(context, title, rows.singleOrNull() ?: summary)
                    .setStyle(inbox(context, rows, ordered.size))
                    .setOngoing(true)
                    .setProgress(100, progress, !totalsKnown || ordered.all { it.cinemanaConverting })
                    .build())
                activeRender = rendered
            }
        }

        val recent = finished.values.sortedByDescending(CompletedNotice::timestamp)
        val ids = recent.map(CompletedNotice::id)
        if (ids != completedRender) {
            if (ids.isEmpty()) manager.cancel(COMPLETED)
            else {
                val rows = recent.take(MAX_LINES).map(CompletedNotice::title)
                manager.notify(COMPLETED,
                    base(context, context.getString(R.string.cn_notice_finished, ids.size), rows.first())
                        .setStyle(inbox(context, rows, ids.size))
                        .setAutoCancel(true)
                        .setCategory(NotificationCompat.CATEGORY_STATUS)
                        .build())
            }
            completedRender = ids
        }
    }

    private fun inbox(context: Context, rows: List<String>, total: Int): NotificationCompat.InboxStyle {
        val style = NotificationCompat.InboxStyle()
        rows.forEach { style.addLine(it) }
        if (total > rows.size) style.setSummaryText(context.getString(R.string.cn_notice_more, total - rows.size))
        return style
    }

    private fun base(context: Context, title: String, text: String): NotificationCompat.Builder {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(buildDownloadsDeepLinkUrl())).apply {
            component = AppIconPlatform.currentLauncherComponent(context)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    // Android requires a notification for the legacy, non-Cinemana UIDT/foreground entry points.
    internal fun buildNotification(context: Context, item: DownloadItem): Notification {
        ensureChannel(context)
        val pause = Intent(context, DownloadsNotificationActionReceiver::class.java).apply {
            action = DownloadsNotificationActionReceiver.actionPause
            putExtra(DownloadsNotificationActionReceiver.extraDownloadId, item.id)
            putExtra(AndroidDownloadScheduler.FILE_NAME, item.fileName)
        }
        return base(context, title(item), size(context, item.downloadedBytes))
            .addAction(0, context.getString(R.string.cn_notice_pause),
                PendingIntent.getBroadcast(context, notificationId(item.id), pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setProgress(100, percent(item.downloadedBytes, item.totalBytes ?: 0), item.totalBytes == null)
            .build()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, context.getString(R.string.cn_notice_channel), NotificationManager.IMPORTANCE_LOW,
            ))
        }
    }

    internal fun notificationId(downloadId: String): Int = (downloadId.hashCode() and Int.MAX_VALUE).coerceAtLeast(1)

    internal fun title(item: DownloadItem): String {
        val season = item.seasonNumber
        val episode = item.episodeNumber
        return if (season != null && episode != null) String.format(Locale.ROOT, "S%02d E%02d %s", season, episode, item.title)
        else item.title
    }

    private fun size(context: Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0L))
    private fun rate(context: Context, bytes: Long) = context.getString(R.string.cn_notice_rate, size(context, bytes))
    private fun percent(bytes: Long, total: Long) = if (total <= 0) 0 else (bytes.toDouble() * 100 / total).toInt().coerceIn(0, 100)
    private data class Sample(val bytes: Long, val at: Long, val rate: Long)
    private data class CompletedNotice(val id: String, val title: String, val timestamp: Long)
}
