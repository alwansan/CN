package com.nuvio.app.features.localaccount

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nuvio.app.core.deeplink.buildMetaDeepLinkUrl
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationRequest
import com.nuvio.app.features.notifications.buildEpisodeReleaseNotificationBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import java.util.UUID

internal actual object CinemanaAccountStorage {
    const val preferences = "cn_cinemana_account"
    const val payload = "state"
    private const val workName = "cn-local-episode-releases"
    private const val immediateWorkName = "$workName-now"
    private const val minimumPeriodicMinutes = 15
    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var context: Context? = null
    private var scheduled: Pair<Boolean, Int>? = null
    @Volatile private var foregroundStarted = false

    fun initialize(context: Context, reload: Boolean = false) = synchronized(lock) {
        if (this.context != null && !reload) return@synchronized
        this.context = context.applicationContext
        val stored = context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(payload, null)
        val loaded = stored?.let(::decode)
            ?: LocalProfileFiles.initialCinemanaAccount(context)
        val state = if (loaded.accountId.isBlank()) loaded.copy(accountId = UUID.randomUUID().toString()) else loaded
        if (stored == null || state != loaded) save(state)
        CinemanaAccount.restore(state)
    }

    fun encode(state: CinemanaAccountState): String = json.encodeToString(CinemanaAccountState.serializer(), state)
    fun decode(payload: String): CinemanaAccountState? = runCatching { json.decodeFromString<CinemanaAccountState>(payload) }.getOrNull()
    fun stored(context: Context): CinemanaAccountState? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(payload, null)?.let(::decode)

    actual fun save(state: CinemanaAccountState) {
        context?.getSharedPreferences(preferences, Context.MODE_PRIVATE)?.edit()?.putString(payload, encode(state))?.apply()
    }

    actual fun transaction(block: () -> Unit) = synchronized(lock, block)

    suspend fun flush(): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val context = context ?: return@synchronized false
            context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit()
                .putString(payload, encode(CinemanaAccount.changes.value)).commit()
        }
    }

    actual fun subscriptionsChanged(active: Boolean, intervalMinutes: Int): Unit = synchronized(lock) {
        val context = context ?: return@synchronized
        val target = active to intervalMinutes
        if (scheduled == target) return@synchronized
        val becameActive = active && scheduled?.first != true
        scheduled = target
        val work = WorkManager.getInstance(context)
        if (active && intervalMinutes > 0) {
            val interval = intervalMinutes.coerceAtLeast(minimumPeriodicMinutes).toLong()
            work.enqueueUniquePeriodicWork(
                workName, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CinemanaEpisodeWorker>(interval, TimeUnit.MINUTES)
                    .setInitialDelay(interval, TimeUnit.MINUTES)
                    .setConstraints(connected)
                    .build(),
            )
        } else work.cancelUniqueWork(workName)
        if (!active) work.cancelUniqueWork(immediateWorkName)
        if (becameActive && foregroundStarted) checkNow(context)
    }

    fun startForegroundChecks(context: Context, accountRestored: Boolean) {
        if (accountRestored) checkNow(context, ExistingWorkPolicy.REPLACE)
        if (foregroundStarted) return
        foregroundStarted = true
        val app = context.applicationContext
        val process = ProcessLifecycleOwner.get()
        process.lifecycleScope.launch {
            process.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                checkNow(app, ExistingWorkPolicy.REPLACE)
                CinemanaAccount.changes.map { account ->
                    account.options(AccountList.Notifications).checkIntervalMinutes.takeIf {
                        it in 1 until minimumPeriodicMinutes && account.entries(AccountList.Subscriptions).isNotEmpty()
                    }
                }.distinctUntilChanged().collectLatest { minutes ->
                    if (minutes != null) while (true) {
                        delay(TimeUnit.MINUTES.toMillis(minutes.toLong()))
                        checkNow(app)
                    }
                }
            }
        }
    }

    private fun checkNow(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        if (CinemanaAccount.changes.value.entries(AccountList.Subscriptions).isEmpty()) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            immediateWorkName, policy,
            OneTimeWorkRequestBuilder<CinemanaEpisodeWorker>().setConstraints(connected).build(),
        )
    }
}

class CinemanaEpisodeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = checking.withLock { checkEpisodes() }

    private suspend fun checkEpisodes(): Result {
        val context = applicationContext
        CinemanaAccountStorage.initialize(context)
        AddonHttpClientProvider.initialize(context)
        AddonStorage.initialize(context)
        AddonRepository.initialize()
        EpisodeReleaseNotificationPlatform.initialize(context)
        var retry = false
        val startedAccount = CinemanaAccount.changes.value
        for (subscription in startedAccount.entries(AccountList.Subscriptions)) {
            val meta = try {
                MetaDetailsRepository.fetch(subscription.type, subscription.id, cacheResult = false, readCache = false)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (meta != null) CinemanaAccount.recordReleases(subscription, meta, startedAccount.accountId) else retry = true
        }
        if (EpisodeReleaseNotificationPlatform.notificationsAuthorized()) {
            val manager = NotificationManagerCompat.from(context)
            val account = CinemanaAccount.changes.value
            if (account.pendingAlerts.isNotEmpty() && !CinemanaAccountStorage.flush()) return Result.retry()
            for (entry in account.pendingAlerts) {
                val current = CinemanaAccount.changes.value
                if (current.pendingAlerts.none { it.key == entry.key }) continue
                if (current.options(AccountList.Notifications).sendAlerts) {
                    val request = EpisodeReleaseNotificationRequest(
                        requestId = "cn-local-${entry.key}",
                        notificationTitle = entry.title,
                        notificationBody = buildEpisodeReleaseNotificationBody(entry.season, entry.episode, entry.episodeTitle),
                        releaseDateIso = entry.released.orEmpty(),
                        deepLinkUrl = buildMetaDeepLinkUrl(entry.type, entry.id, entry.videoId),
                        backdropUrl = entry.artwork,
                    )
                    val notification = EpisodeReleaseNotificationPlatform.buildNotification(
                        context, request, notificationChannel = localReleaseChannel(context), onlyAlertOnce = true,
                    )
                    try {
                        manager.notify(request.requestId, 0, notification)
                    } catch (_: SecurityException) {
                        return Result.success()
                    }
                }
                CinemanaAccount.alertDelivered(entry.key)
            }
        }
        return if (retry) Result.retry() else Result.success()
    }

    private companion object {
        val checking = Mutex()
    }
}

private fun localReleaseChannel(context: Context): String {
    val id = "cn_local_episode_releases"
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(android.app.NotificationChannel(
            id, if (java.util.Locale.getDefault().language == "ar") "حلقات سينمانا الجديدة" else "Cinemana episode releases",
            android.app.NotificationManager.IMPORTANCE_DEFAULT,
        ))
    }
    return id
}
