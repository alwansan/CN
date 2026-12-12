package com.nuvio.app.features.localaccount

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nuvio.app.core.deeplink.buildMetaDeepLinkUrl
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationRequest
import com.nuvio.app.features.notifications.buildEpisodeReleaseNotificationBody
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

internal actual object CinemanaAccountStorage {
    const val preferences = "cn_cinemana_account"
    const val payload = "state"
    private const val workName = "cn-local-episode-releases"
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var context: Context? = null

    fun initialize(context: Context, reload: Boolean = false) = synchronized(lock) {
        if (this.context != null && !reload) return@synchronized
        this.context = context.applicationContext
        val stored = context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(payload, null)
        val state = stored?.let { runCatching { json.decodeFromString<CinemanaAccountState>(it) }.getOrNull() }
            ?: LocalProfileFiles.initialCinemanaAccount(context)
        if (stored == null) save(state)
        CinemanaAccount.restore(state)
    }

    fun encode(state: CinemanaAccountState): String = json.encodeToString(CinemanaAccountState.serializer(), state)

    actual fun save(state: CinemanaAccountState) {
        context?.getSharedPreferences(preferences, Context.MODE_PRIVATE)?.edit()?.putString(payload, encode(state))?.apply()
    }

    actual fun transaction(block: () -> Unit) = synchronized(lock, block)

    actual fun subscriptionsChanged(active: Boolean) {
        val context = context ?: return
        val work = WorkManager.getInstance(context)
        if (active) {
            work.enqueueUniquePeriodicWork(
                workName, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CinemanaEpisodeWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        } else work.cancelUniqueWork(workName)
    }
}

class CinemanaEpisodeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        CinemanaAccountStorage.initialize(context)
        AddonStorage.initialize(context)
        AddonRepository.initialize()
        EpisodeReleaseNotificationPlatform.initialize(context)
        var retry = false
        for (subscription in CinemanaAccount.changes.value.entries(AccountList.Subscriptions)) {
            val meta = try {
                MetaDetailsRepository.fetch(subscription.type, subscription.id, cacheResult = false, readCache = false)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (meta != null) CinemanaAccount.recordReleases(subscription, meta) else retry = true
        }
        if (EpisodeReleaseNotificationPlatform.notificationsAuthorized()) {
            val manager = NotificationManagerCompat.from(context)
            val account = CinemanaAccount.changes.value
            for (entry in account.pendingAlerts) {
                if (account.options(AccountList.Notifications).sendAlerts) {
                    val request = EpisodeReleaseNotificationRequest(
                        requestId = "cn-local-${entry.key}",
                        notificationTitle = entry.title,
                        notificationBody = buildEpisodeReleaseNotificationBody(entry.season, entry.episode, entry.episodeTitle),
                        releaseDateIso = entry.released.orEmpty(),
                        deepLinkUrl = buildMetaDeepLinkUrl(entry.type, entry.id, entry.videoId),
                        backdropUrl = entry.artwork,
                    )
                    manager.notify(request.requestId, 0, EpisodeReleaseNotificationPlatform.buildNotification(context, request))
                }
                CinemanaAccount.alertDelivered(entry.key)
            }
        }
        return if (retry) Result.retry() else Result.success()
    }
}
