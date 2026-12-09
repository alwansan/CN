package com.nuvio.app.features.cinemana

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.downloads.DownloadDetailsTarget
import com.nuvio.app.features.downloads.DownloadFailure
import com.nuvio.app.features.downloads.DownloadFailureReason
import com.nuvio.app.features.downloads.DownloadsFailureHistory
import com.nuvio.app.features.downloads.CinemanaDownloadLimits
import com.nuvio.app.features.downloads.CinemanaDownloadPower
import com.nuvio.app.features.downloads.DownloadsLiveStatusPlatform
import com.nuvio.app.features.downloads.DownloadsPlatformDownloader
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.matchesCinemanaEntry
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cn_download_batch_save_failed
import nuvio.composeapp.generated.resources.cn_download_batch_result
import org.jetbrains.compose.resources.getString

private const val TAG = "CinemanaBatch"
private const val PROFILE = "profile"
private const val BATCH_ID = "batch"
private const val MAX_ATTEMPTS = 6

@Serializable
private data class EpisodeRequest(
    val id: String,
    val title: String,
    val season: Int?,
    val episode: Int?,
    val thumbnail: String?,
    val height: Int?,
    val exact: Boolean,
    val attempts: Int = 0,
    val outcome: Outcome = Outcome.Pending,
    val reason: DownloadFailureReason? = null,
) {
    val video get() = MetaVideo(id, title, season = season, episode = episode, thumbnail = thumbnail)
    val choice get() = CinemanaBatchChoice(video, height, exact)
}

@Serializable
private enum class Outcome { Pending, Queued, Existing, Unavailable }

@Serializable
private data class SavedBatch(
    val id: String,
    val profile: Int,
    val metaId: String,
    val type: String,
    val title: String,
    val poster: String?,
    val background: String?,
    val logo: String?,
    val requests: List<EpisodeRequest>,
    val waitingToRetry: Boolean = false,
    val orderEpisodes: Boolean = false,
) {
    val meta get() = MetaDetails(metaId, type, title, poster = poster, background = background, logo = logo)
    val progress get() = CinemanaBatchProgress(
        metaId = metaId,
        profile = profile,
        total = requests.size,
        title = title,
        queued = requests.count { it.outcome == Outcome.Queued },
        existing = requests.count { it.outcome == Outcome.Existing },
        failed = requests.filter { it.outcome == Outcome.Unavailable }.map { it.choice },
        waitingToRetry = waitingToRetry,
        id = id,
    )

    fun failure(request: EpisodeRequest) = DownloadFailure(
        "batch:$id:${request.id}",
        DownloadDetailsTarget(metaId, type, title, request.id, request.season, request.episode, request.title),
        request.reason ?: DownloadFailureReason.Admission,
    )
}

internal actual object CinemanaBatchDownloads {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val files = Mutex()
    private val admissionLocks = ConcurrentHashMap<Int, Mutex>()
    private val state = MutableStateFlow<CinemanaBatchProgress?>(null)
    actual val progress = state.asStateFlow()
    @Volatile private var context: Context? = null

    @Synchronized
    fun initialize(application: Context) {
        if (!builtinCinemanaAvailable || context != null) return
        val app = application.applicationContext
        context = app
        scope.launch {
            ProfileRepository.state.map { it.activeProfile?.profileIndex }.distinctUntilChanged().collect { profile ->
                guarded {
                    files.withLock {
                        val batch = profile?.let { load(app, it) }
                        if (batch != null) {
                            val legacy = batch.requests.filter { it.outcome == Outcome.Unavailable && it.reason == null }
                            if (legacy.isNotEmpty()) {
                                save(app, batch.copy(requests = batch.requests.map {
                                    if (it in legacy) it.copy(reason = DownloadFailureReason.Admission) else it
                                }), legacy.map(batch::failure))
                            }
                        }
                        state.value = batch?.progress
                        if (batch?.progress?.isRunning == true) schedule(app, batch, wake = true)
                    }
                }
            }
        }
    }

    actual suspend fun start(meta: MetaDetails, profile: Int, choices: List<CinemanaBatchChoice>): String? {
        val app = context ?: return null
        if (choices.isEmpty() || !meta.supportsCinemanaDownload() || !active(profile)) return null
        return withContext(Dispatchers.IO + NonCancellable) {
            try {
                files.withLock {
                    if (!active(profile)) return@withLock null
                    val previous = load(app, profile)
                    if (previous?.progress?.isRunning == true) {
                        schedule(app, previous)
                        return@withLock null
                    }
                    val requests = choices.filter { it.episode.supportsCinemanaDownload() }
                        .distinctBy { it.episode.id }.map { (episode, height, exact) ->
                            EpisodeRequest(episode.id, episode.title, episode.season, episode.episode,
                                meta.cinemanaDownloadArtwork(episode), height, exact)
                        }
                    if (requests.isEmpty()) return@withLock null
                    val batch = SavedBatch(
                        UUID.randomUUID().toString(), profile, meta.id, meta.type, meta.name,
                        meta.poster, meta.background, meta.logo, requests,
                        orderEpisodes = CinemanaDownloadLimits.values.value.orderBatchEpisodes,
                    )
                    save(app, batch)
                    schedule(app, batch)
                    batch.id
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Could not start the batch", error)
                null
            }
        }
    }

    internal suspend fun work(app: Context, profile: Int, batchId: String): Boolean =
        admissionLocks.getOrPut(profile) { Mutex() }.withLock { prepare(app, profile, batchId) }

    internal fun isPreparingOrderedBatch(app: Context, profile: Int, batchId: String): Boolean =
        load(app, profile)?.let { it.id == batchId && it.orderEpisodes && it.requests.any { request -> request.outcome == Outcome.Pending } } == true

    private suspend fun prepare(app: Context, profile: Int, batchId: String): Boolean {
        // Keep account-scoped admission suspended until this profile has been restored by the app.
        if (context == null || !active(profile)) return false
        if (!CinemanaDownloadPower.allowed(app)) {
            DownloadsLiveStatusPlatform.requireBatterySettings(app)
            return false
        }
        val saved = files.withLock { load(app, profile) }?.takeIf { it.id == batchId } ?: return true
        if (!saved.progress.isRunning) {
            if (saved.orderEpisodes) DownloadsPlatformDownloader.scheduler(app).scheduleOrderedTransfers()
            return true
        }
        val meta = saved.meta
        val requests = saved.requests.associateByTo(linkedMapOf()) { it.id }
        var waitingToRetry = false
        if (saved.waitingToRetry && active(profile)) state.value = saved.progress.copy(waitingToRetry = false)
        var dirty = 0
        val newFailures = mutableListOf<DownloadFailure>()
        suspend fun checkpoint(force: Boolean = false) {
            if (dirty == 0 && !force) return
            files.withLock {
                save(app, saved.copy(requests = requests.values.toList(), waitingToRetry = waitingToRetry), newFailures)
            }
            dirty = 0
            newFailures.clear()
        }
        fun record(request: EpisodeRequest, outcome: Outcome, reason: DownloadFailureReason) {
            val attempts = request.attempts + 1
            val finalOutcome = if (outcome == Outcome.Pending && attempts >= MAX_ATTEMPTS) Outcome.Unavailable else outcome
            val next = request.copy(
                attempts = attempts,
                outcome = finalOutcome,
                reason = reason.takeIf { finalOutcome == Outcome.Unavailable },
            )
            requests[request.id] = next
            if (finalOutcome == Outcome.Unavailable) newFailures += saved.failure(next)
            dirty++
        }
        suspend fun scanPending(): Boolean {
            val pending = requests.values.filter { it.outcome == Outcome.Pending }
            for (chunk in pending.chunked(CINEMANA_METADATA_WAVE)) {
                if (!active(profile)) return false
                val existing = withContext(Dispatchers.Main.immediate) {
                    if (active(profile)) DownloadsRepository.cinemanaEntries(meta.id) else emptyList()
                }
                if (!active(profile)) return false
                val wave = chunk.filterNot { request ->
                    existing.any { it.matchesCinemanaEntry(meta.id, request.id, request.season, request.episode) }
                        .also { if (it) record(request, Outcome.Existing, DownloadFailureReason.Admission) }
                }
                if (wave.isEmpty()) {
                    checkpoint()
                    continue
                }
                val responses = mutableMapOf<Int, Int>()
                var rateLimited = false
                resolveCinemanaDownloadWave(meta, wave.map { it.video }, includeSubtitles = true) { episode, streams, status ->
                    val request = requests.getValue(episode.id)
                    if (!active(profile)) return@resolveCinemanaDownloadWave
                    responses[status] = (responses[status] ?: 0) + 1
                    if (status == 429) {
                        rateLimited = true
                        return@resolveCinemanaDownloadWave
                    }
                    val stream = request.choice.selectStream(streams)
                    val reason = when {
                        status == 404 || status == 410 -> DownloadFailureReason.MissingEpisode
                        status != 200 -> DownloadFailureReason.Provider
                        stream == null -> DownloadFailureReason.MissingQuality
                        else -> DownloadFailureReason.Admission
                    }
                    val outcome = when {
                        status == 404 || status == 410 -> Outcome.Unavailable
                        status != 200 -> Outcome.Pending
                        stream == null -> Outcome.Unavailable
                        else -> admit(profile, meta, episode, stream, saved.id.takeIf { saved.orderEpisodes })
                    }
                    if (!active(profile) && outcome == Outcome.Pending) return@resolveCinemanaDownloadWave
                    record(request, outcome, reason)
                    if (dirty >= 8) checkpoint()
                }
                checkpoint()
                Log.i(TAG, "Wave: requested=${wave.size}, responses=$responses, limited=$rateLimited")
                if (rateLimited) return true
            }
            return false
        }
        try {
            val pendingBefore = requests.values.count { it.outcome == Outcome.Pending }
            val limited = scanPending()
            val pendingAfter = requests.values.count { it.outcome == Outcome.Pending }
            if (!limited && active(profile) && pendingAfter in 1 until pendingBefore) {
                // Retry isolated failures once in this worker; a fully unavailable server or
                // HTTP 429 is left to WorkManager's backoff and Rust's provider cooldown.
                delay(3_000)
                scanPending()
            }
        } finally {
            waitingToRetry = requests.values.any { it.outcome == Outcome.Pending }
            withContext(NonCancellable) {
                checkpoint(force = waitingToRetry)
                if (saved.orderEpisodes && !waitingToRetry) {
                    DownloadsPlatformDownloader.scheduler(app).scheduleOrderedTransfers()
                }
            }
        }
        return !waitingToRetry
    }

    private fun active(profile: Int): Boolean = ProfileRepository.state.value.activeProfile?.profileIndex == profile

    private suspend fun admit(
        profile: Int,
        meta: MetaDetails,
        episode: MetaVideo,
        stream: StreamItem,
        orderedBatch: String?,
    ): Outcome = withContext(Dispatchers.Main.immediate) {
        if (!active(profile)) return@withContext Outcome.Pending
        try {
            // The process can die after the transfer is saved and before the batch checkpoint.
            val managed = DownloadsPlatformDownloader.findManagedCinemana(profile, meta.id, episode.id, episode.season, episode.episode)
            if (managed != null) {
                DownloadsRepository.mergePortableDownloads(listOf(managed))
                Outcome.Existing
            } else when (enqueueCinemana(meta, episode, stream, orderedBatch)) {
                DownloadEnqueueResult.Started, DownloadEnqueueResult.Replaced -> Outcome.Queued
                DownloadEnqueueResult.AlreadySaved -> Outcome.Existing
                else -> Outcome.Unavailable
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w(TAG, "Episode admission will retry", error)
            Outcome.Pending
        }
    }

    private fun schedule(app: Context, batch: SavedBatch, wake: Boolean = false) {
        val work = OneTimeWorkRequestBuilder<CinemanaBatchWorker>()
            .setInputData(workDataOf(PROFILE to batch.profile, BATCH_ID to batch.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 20, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(
            "cn-batch-${batch.id}", if (wake) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, work,
        )
    }

    private fun file(app: Context, profile: Int) =
        AtomicFile(File(app.filesDir, "cn-batches/$profile.json"))

    private fun load(app: Context, profile: Int): SavedBatch? = try {
        json.decodeFromString<SavedBatch>(file(app, profile).readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        null
    }

    private suspend fun save(app: Context, batch: SavedBatch, failures: List<DownloadFailure> = emptyList()) {
        if (failures.isNotEmpty()) withContext(Dispatchers.Main.immediate) {
            DownloadsFailureHistory.record(batch.profile, failures)
        }
        val previous = state.value
        val progress = batch.progress
        val file = file(app, batch.profile)
        val output = file.startWrite()
        try {
            output.write(json.encodeToString(batch).encodeToByteArray())
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
        if (active(batch.profile)) {
            state.value = progress
            if (!progress.isRunning && previous?.isRunning == true && previous.id == progress.id) {
                withContext(Dispatchers.Main.immediate) {
                    if (active(batch.profile)) NuvioToastController.show(getString(
                        Res.string.cn_download_batch_result, progress.queued, progress.existing, progress.failed.size,
                    ))
                }
            }
        }
    }

    private suspend fun guarded(action: suspend () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e(TAG, "Could not save or restore the batch", error)
            withContext(Dispatchers.Main) {
                NuvioToastController.show(getString(Res.string.cn_download_batch_save_failed))
            }
        }
    }
}

internal class CinemanaBatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(BATCH_ID) ?: return Result.failure()
        val profile = inputData.getInt(PROFILE, -1)
        if (profile < 0) return Result.failure()
        return try {
            val finished = withContext(Dispatchers.IO) {
                withTimeoutOrNull(TimeUnit.MINUTES.toMillis(8)) {
                    CinemanaBatchDownloads.work(applicationContext, profile, id)
                }
            }
            if (finished == true) Result.success() else Result.retry()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e(TAG, "Batch worker will retry", error)
            Result.retry()
        }
    }
}
