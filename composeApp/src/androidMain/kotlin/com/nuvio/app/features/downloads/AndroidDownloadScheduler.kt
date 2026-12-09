package com.nuvio.app.features.downloads

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.Network
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.CinemanaBatchDownloads
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.core.storage.CinemanaDocuments
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool

internal class AndroidDownloadScheduler(val context: Context) {
    val store = AndroidDownloadStore(File(context.filesDir, "download-transfers"))
    val directory = File(context.filesDir, "downloads")
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class CinemanaRun(val work: Deferred<Boolean>, var phase: CinemanaVideoPhase = CinemanaVideoPhase.Starting)
    private val cinemanaRuns = mutableMapOf<String, CinemanaRun>()
    private val pipelineWorkers = Semaphore(10)
    private val muxWorkers = Semaphore(4)

    fun enqueue(item: DownloadItem): AndroidDownloadTransfer {
        val previous = store.get(item.fileName)
        val transfer = store.begin(item)
        val existing = previous?.generation == transfer.generation
        if (existing && item.isCinemanaTransfer) return transfer
        try {
            if (Build.VERSION.SDK_INT >= 34 && !item.isCinemanaTransfer) {
                if (existing) return transfer
                check(jobScheduler().schedule(buildJob(transfer)) == JobScheduler.RESULT_SUCCESS) {
                    "Android could not start the download. Open the app and try again."
                }
            } else {
                if (transfer.item.cinemanaOrderedBatch == null) enqueueWorker(transfer, keepExisting = existing)
                else if (previous != null) scheduleOrderedTransfers()
            }
        } catch (error: Exception) {
            if (item.providerAddonId == CINEMANA_STREAM_ADDON_ID) {
                cleanupScope.launch { CinemanaDownloadDiagnostics.record(context, "job_schedule_failed") }
            }
            fail(transfer, error)
        }
        return store.get(item.fileName) ?: transfer
    }

    suspend fun publishPendingCinemana(profile: Int): List<DownloadItem> {
        val migrated = mutableListOf<DownloadItem>()
        for (transfer in store.transfers.value.values) {
            val item = transfer.item
            val saved = item.cinemanaOutput ?: continue
            val uri = item.localFileUri ?: continue
            if (item.status != DownloadStatus.Completed || item.cinemanaProfile != profile || !uri.startsWith("file:")) continue
            lock(item.fileName).withLock {
                if (store.get(item.fileName) != transfer) return@withLock
                val output = AndroidRustTransfer.PipelineOutput(
                    File(java.net.URI(uri)).path, saved.relativePath,
                    AndroidRustTransfer.PipelineReceipt(saved.bytes, saved.sha256),
                )
                val shared = try {
                    CinemanaMediaLibrary.publish(context, item, output)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    null
                } ?: return@withLock
                val updated = store.update(item.fileName, transfer.generation) { current ->
                    current.copy(item = current.item.copy(localFileUri = shared, cinemanaOutput = null))
                } ?: return@withLock
                runCatching { AndroidRustTransfer.discardCinemana(context, item) }
                migrated.add(updated.item)
            }
        }
        return migrated
    }

    fun recoverInterruptedCinemana() {
        cleanupScope.launch {
            for (initial in store.transfers.value.values.sortedByDescending { it.item.cinemanaConverting || it.item.cinemanaMuxQueued }) {
                if (!initial.item.isCinemanaTransfer) continue
                val restored = store.update(initial.item.fileName, initial.generation) { transfer ->
                    if (transfer.item.status == DownloadStatus.Failed &&
                        (transfer.retryOnRecovery || isLegacyInterruptedDownload(transfer.item.errorMessage))
                    ) {
                        transfer.copy(
                            item = transfer.item.copy(status = DownloadStatus.Downloading, errorMessage = null, cinemanaRetrying = true),
                            retryCount = 0, retryOnRecovery = false,
                        )
                    } else transfer
                } ?: continue
                if (!isActive(restored)) continue
                try {
                    if (initial.item.status != restored.item.status) {
                        withContext(Dispatchers.Main) { DownloadsRepository.reattachBackgroundDownload(restored.item.id) }
                    }
                    if (restored.item.cinemanaOrderedBatch != null) continue
                    if (Build.VERSION.SDK_INT >= 34 && jobScheduler().getPendingJob(restored.jobId) != null) continue
                    // KEEP retains pending work and allows a new ticket if the previous one finished.
                    enqueueWorker(restored, keepExisting = true)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    CinemanaDownloadDiagnostics.record(context, "job_recovery_schedule_failed")
                }
            }
            scheduleOrderedTransfers()
        }
    }

    fun scheduleOrderedTransfers() {
        cleanupScope.launch {
            val batches = store.transfers.value.values.filter {
                it.item.isCinemanaTransfer && it.item.cinemanaOrderedBatch != null && isActive(it)
            }.groupBy { it.item.cinemanaOrderedBatch }
            for (batch in batches.values) {
                val next = synchronized(cinemanaRuns) { nextOrderedVideo(batch) } ?: continue
                try {
                    if (!isOrderedBatchPreparing(next)) enqueueWorker(next, keepExisting = true)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    CinemanaDownloadDiagnostics.record(context, "job_recovery_schedule_failed")
                }
            }
        }
    }

    private fun isOrderedBatchPreparing(transfer: AndroidDownloadTransfer): Boolean {
        val batch = transfer.item.cinemanaOrderedBatch ?: return false
        val profile = transfer.item.cinemanaProfile ?: return false
        return CinemanaBatchDownloads.isPreparingOrderedBatch(context, profile, batch)
    }

    private fun nextOrderedVideo(batch: Collection<AndroidDownloadTransfer>): AndroidDownloadTransfer? =
        orderedCinemanaNext(batch, cinemanaRuns.mapValues { it.value.phase }, CinemanaDownloadLimits.values.value.video)

    private fun changeVideoPhase(transfer: AndroidDownloadTransfer, phase: CinemanaVideoPhase) {
        if (transfer.item.cinemanaOrderedBatch == null) return
        synchronized(cinemanaRuns) {
            val entry = cinemanaRuns[transfer.generation] ?: return
            if (phase <= entry.phase) return
            entry.phase = phase
        }
        scheduleOrderedTransfers()
    }

    suspend fun runCinemanaWorker(
        transfer: AndroidDownloadTransfer,
        onProgress: (AndroidDownloadTransfer) -> Unit,
    ): Boolean {
        if (isOrderedBatchPreparing(transfer)) return false
        val id = transfer.generation
        val run = synchronized(cinemanaRuns) {
            cinemanaRuns[id]?.work ?: run {
                val batch = transfer.item.cinemanaOrderedBatch
                if (batch != null) {
                    val ready = store.transfers.value.values.filter { it.item.cinemanaOrderedBatch == batch && isActive(it) }
                    if (nextOrderedVideo(ready)?.generation != id) return false
                }
                cleanupScope.async(start = CoroutineStart.LAZY) {
                    execute(transfer, onProgress = onProgress)
                }.also { started ->
                    val entry = CinemanaRun(started)
                    cinemanaRuns[id] = entry
                    started.invokeOnCompletion {
                        synchronized(cinemanaRuns) { cinemanaRuns.remove(id, entry) }
                        notifyCurrent(transfer.item.fileName)
                        if (batch != null) scheduleOrderedTransfers()
                    }
                }
            }
        }
        try {
            return run.await()
        } catch (cancelled: CancellationException) {
            // JobScheduler can withdraw its duplicate WorkManager execution while the
            // app is visible. The transfer belongs to the app until it leaves the screen.
            if (!isActive(transfer) || !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                run.cancel()
            }
            throw cancelled
        }
    }

    private fun enqueueWorker(transfer: AndroidDownloadTransfer, keepExisting: Boolean) {
        val work = OneTimeWorkRequestBuilder<DownloadsTransferWorker>()
            .setInputData(workDataOf(FILE_NAME to transfer.item.fileName, GENERATION to transfer.generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(
                if (transfer.item.isCinemanaTransfer) BackoffPolicy.LINEAR else BackoffPolicy.EXPONENTIAL,
                if (transfer.item.isCinemanaTransfer) 10L else 30L,
                TimeUnit.SECONDS,
            )
            .build()
        val operation = WorkManager.getInstance(context).enqueueUniqueWork(
            workName(transfer), if (keepExisting) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, work,
        )
        operation.result.addListener({
            try {
                operation.result.get()
            } catch (error: Exception) {
                fail(transfer, error)
                notifyCurrent(transfer.item.fileName)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @RequiresApi(34)
    internal fun buildJob(transfer: AndroidDownloadTransfer): JobInfo =
        JobInfo.Builder(transfer.jobId, ComponentName(context, DownloadsTransferJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setEstimatedNetworkBytes(transfer.item.totalBytes ?: JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), 0L)
            .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(PersistableBundle().apply {
                putString(FILE_NAME, transfer.item.fileName)
                putString(GENERATION, transfer.generation)
            })
            .build()

    @RequiresApi(34)
    private fun jobScheduler(): JobScheduler =
        context.getSystemService(JobScheduler::class.java).forNamespace(JOB_NAMESPACE)

    fun restore(item: DownloadItem): DownloadItem {
        var transfer = store.get(item.fileName)?.takeIf { it.item.id == item.id }
            ?: return if (item.status == DownloadStatus.Downloading) {
                item.copy(status = DownloadStatus.Paused, errorMessage = null)
            } else item
        if (transfer.item.status == DownloadStatus.Downloading && Build.VERSION.SDK_INT >= 34 &&
            transfer.item.providerAddonId != CINEMANA_STREAM_ADDON_ID &&
            jobScheduler().getPendingJob(transfer.jobId) == null) {
            pause(item.fileName)
            transfer = store.get(item.fileName) ?: transfer
        }
        return transfer.item
    }

    fun pause(fileName: String) {
        val transfer = store.get(fileName) ?: return
        if (transfer.item.status != DownloadStatus.Downloading) return
        val paused = store.update(fileName, transfer.generation) {
            it.copy(item = it.item.copy(status = DownloadStatus.Paused, errorMessage = null))
        }
        cancelScheduled(transfer)
        if (transfer.item.cinemanaOrderedBatch != null) scheduleOrderedTransfers()
        paused?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    fun remove(fileName: String) {
        val transfer = store.get(fileName)
        store.remove(fileName)
        transfer?.let(::cancelScheduled)
        if (transfer?.item?.cinemanaOrderedBatch != null) scheduleOrderedTransfers()
        transfer?.let { DownloadsLiveStatusPlatform.removeNotification(it.item.id) }
        cleanupScope.launch {
            lock(fileName).withLock {
                if (store.get(fileName) == null) {
                    if (transfer != null) runCatching { AndroidRustTransfer.discardCinemana(context, transfer.item) }
                    File(directory, "$fileName.part").delete()
                    DownloadSubtitleStorage(File(directory, fileName).toURI().toString()).remove()
                }
            }
        }
    }

    suspend fun deleteFiles(item: DownloadItem, deleteMedia: suspend (DownloadItem) -> Boolean): Boolean {
        val name = item.fileName
        if (!CinemanaDocuments.validComponent(name)) return false
        store.get(name)?.takeIf { it.item.id == item.id }?.let {
            if (it.item.status == DownloadStatus.Downloading) pause(name) else cancelScheduled(it)
        }
        return lock(name).withLock {
            val transfer = store.get(name)
            if (transfer != null && transfer.item.id != item.id) return@withLock false
            val partial = File(directory, "$name.part")
            if (partial.exists() && !partial.delete()) return@withLock false
            val current = transfer?.item ?: item
            try {
                AndroidRustTransfer.discardCinemana(
                    context, current,
                    removeUnpublishedOutput = current.localFileUri == null && item.localFileUri == null,
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w("CNDownloads", "Could not discard the selected download's staging files", error)
                return@withLock false
            }
            if (!deleteMedia(current)) return@withLock false
            DownloadSubtitleStorage(File(directory, name).toURI().toString()).remove()
            store.remove(name)
            DownloadsLiveStatusPlatform.removeNotification(item.id)
            if (item.cinemanaOrderedBatch != null) scheduleOrderedTransfers()
            true
        }
    }

    private fun cancelScheduled(transfer: AndroidDownloadTransfer) {
        synchronized(cinemanaRuns) { cinemanaRuns[transfer.generation]?.work }?.cancel()
        if (Build.VERSION.SDK_INT >= 34) jobScheduler().cancel(transfer.jobId)
        if (Build.VERSION.SDK_INT < 34 || transfer.item.providerAddonId == CINEMANA_STREAM_ADDON_ID) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(transfer))
        }
    }

    suspend fun execute(
        transfer: AndroidDownloadTransfer,
        network: Network? = null,
        onProgress: (AndroidDownloadTransfer) -> Unit,
    ): Boolean = lock(transfer.item.fileName).withLock {
        val fileName = transfer.item.fileName
        if (!isActive(transfer)) return@withLock false
        val cinemana = transfer.item.providerAddonId == CINEMANA_STREAM_ADDON_ID
        if (cinemana) CinemanaDownloadDiagnostics.record(context, "transfer_started")
        val destination = File(directory, fileName)
        val client = if (network != null) {
            downloadHttpClient.newBuilder()
                .socketFactory(network.socketFactory)
                .dns { network.getAllByName(it).toList() }
                .connectionPool(ConnectionPool())
                .build()
        } else downloadHttpClient
        try {
            if (network == null && AndroidRustTransfer.supportsPipeline(context, transfer.item)) {
                updateActive(transfer, durable = false) {
                    it.copy(item = it.item.copy(
                        cinemanaQueued = false, cinemanaRetrying = false,
                        cinemanaConverting = false, cinemanaMuxQueued = false,
                    ))
                }
                val previous = CinemanaMediaLibrary.previous(context, transfer.item)
                if (previous != null) {
                    if (updateActive(transfer) { it.copy(item = previous) } != null) {
                        runCatching { AndroidRustTransfer.discardCinemana(context, transfer.item, sharedOnly = true) }
                    }
                    return@withLock false
                }
                var lastReportAt = 0L
                val report: (Long, Long?) -> Unit = { bytes, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastReportAt >= 800L || bytes == total) {
                        lastReportAt = now
                        updateActive(transfer, durable = false) {
                            it.copy(item = it.item.copy(
                                downloadedBytes = maxOf(it.item.downloadedBytes, bytes),
                                totalBytes = total ?: it.item.totalBytes,
                                cinemanaRetrying = false,
                            ))
                        }?.let(onProgress)
                    }
                }
                val onMux: (Boolean) -> Unit = { started ->
                    updateActive(transfer) {
                        it.copy(item = it.item.copy(cinemanaConverting = started, cinemanaMuxQueued = !started))
                    }?.let(onProgress)
                }
                val output = runCinemanaWithRecovery(transfer, report, onMux)
                currentCoroutineContext().ensureActive()
                if (!isActive(transfer)) return@withLock false
                val shared = try {
                    CinemanaMediaLibrary.publish(
                        context, transfer.item.copy(cinemanaOmittedSubtitles = output.omittedSubtitles), output,
                    )
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.w("CNDownloads", "Cinemana receipt not committed; keeping the verified MKV and its recovery state")
                    null
                }
                CinemanaDownloadDiagnostics.record(context, if (shared == null) "mkv_receipt_pending" else "mkv_published")
                val completed = updateActive(transfer) { current ->
                    current.copy(item = current.item.copy(
                        status = DownloadStatus.Completed,
                        localFileUri = shared ?: File(output.path).toURI().toString(),
                        downloadedBytes = output.receipt.bytes,
                        totalBytes = output.receipt.bytes,
                        errorMessage = null,
                        cinemanaConverting = false,
                        cinemanaMuxQueued = false,
                        cinemanaRetrying = false,
                        cinemanaQueued = false,
                        cinemanaOmittedSubtitles = output.omittedSubtitles,
                        cinemanaOutput = if (shared == null) CinemanaSavedOutput(
                            output.relativePath, output.receipt.bytes, output.receipt.sha256,
                        ) else null,
                    ))
                }
                if (completed?.item?.status == DownloadStatus.Completed && shared != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { AndroidRustTransfer.discardCinemana(context, transfer.item) }
                    }
                }
                return@withLock false
            }
            if (cinemana && CinemanaStorage.supportsDirectAccess(context)) {
                throw CinemanaPipelineException("invalid_plan", "This Cinemana download cannot use the shared MKV workspace")
            }
            DownloadSubtitles.prepare(transfer.item, destination.toURI().toString())
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            var lastProgressAt = 0L
            val headersReceived: (Long?, String?) -> Unit = { total, validator ->
                updateActive(transfer) { it.copy(validator = validator, item = it.item.copy(totalBytes = total)) }
            }
            val progressReceived: (Long, Long?) -> Unit = { bytes, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgressAt >= 1_000L || bytes == total) {
                    lastProgressAt = now
                    updateActive(transfer) {
                        it.copy(item = it.item.copy(downloadedBytes = bytes, totalBytes = total))
                    }?.let(onProgress)
                }
            }
            val partial = when {
                destination.isFile -> destination
                // UIDT jobs with a system-assigned Network must use its SocketFactory and DNS.
                network == null && transfer.item.providerAddonId == CINEMANA_STREAM_ADDON_ID &&
                    AndroidRustTransfer.available -> AndroidRustTransfer.download(
                    transfer.item, directory, transfer.validator, headersReceived, progressReceived,
                )
                else -> transferAndroidDownload(
                    transfer.item, directory, transfer.validator, client, headersReceived, progressReceived,
                )
            }
            currentCoroutineContext().ensureActive()
            updateActive(transfer) { current ->
                if (partial != destination && !partial.renameTo(destination)) {
                    throw IOException("Could not finalize the downloaded file")
                }
                val bytes = destination.length()
                current.copy(item = current.item.copy(
                    status = DownloadStatus.Completed,
                    localFileUri = destination.toURI().toString(),
                    downloadedBytes = bytes,
                    totalBytes = bytes,
                    errorMessage = null,
                ))
            }
            false
        } catch (cancelled: CancellationException) {
            if (cinemana && isActive(transfer)) {
                updateActive(transfer) { it.copy(item = it.item.copy(cinemanaRetrying = true)) }
            }
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            val current = store.get(fileName) ?: return@withLock false
            val attempts = if (cinemana && current.item.downloadedBytes > transfer.item.downloadedBytes) 0 else current.retryCount
            val retryable = shouldRetryAndroidDownload(error, 0)
            val retry = if (cinemana) retryable && attempts < 8 else shouldRetryAndroidDownload(error, attempts)
            if (cinemana) {
                val reason = when (error) {
                    is DownloadHttpException -> "http_${error.statusCode}"
                    is CinemanaPipelineException -> error.reason
                    else -> "android_download_error"
                }
                val phase = if (retry) "transfer_retry" else "transfer_failed"
                CinemanaDownloadDiagnostics.record(context, "${phase}_$reason")
            }
            if (retry) updateActive(transfer) {
                it.copy(
                    retryCount = attempts + 1,
                    item = it.item.copy(cinemanaRetrying = cinemana),
                )
            } else fail(transfer, error, retryOnRecovery = cinemana && retryable)
            retry
        } finally {
            if (network != null) withContext(NonCancellable + Dispatchers.IO) { client.connectionPool.evictAll() }
        }
    }

    fun isActive(transfer: AndroidDownloadTransfer): Boolean = store.get(transfer.item.fileName)?.let {
        it.generation == transfer.generation && it.item.status == DownloadStatus.Downloading
    } == true

    fun fail(transfer: AndroidDownloadTransfer, error: Exception, retryOnRecovery: Boolean = false) {
        updateActive(transfer) {
            val message = if (error is CinemanaPipelineException && error.reason == "source_unavailable") {
                context.getString(com.nuvio.app.R.string.cn_download_source_unavailable)
            } else error.message ?: "Download failed"
            it.copy(
                item = it.item.copy(status = DownloadStatus.Failed, errorMessage = message, cinemanaRetrying = false),
                retryOnRecovery = retryOnRecovery,
            )
        }
        if (transfer.item.cinemanaOrderedBatch != null) scheduleOrderedTransfers()
    }

    fun notifyCurrent(fileName: String) {
        store.get(fileName)?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    private fun updateActive(
        transfer: AndroidDownloadTransfer,
        durable: Boolean = true,
        update: (AndroidDownloadTransfer) -> AndroidDownloadTransfer,
    ): AndroidDownloadTransfer? = store.update(transfer.item.fileName, transfer.generation, durable) {
        if (it.item.status == DownloadStatus.Downloading) {
            update(it).let { changed -> changed.copy(item = changed.item.copy(updatedAtEpochMs = System.currentTimeMillis())) }
        } else it
    }

    private suspend fun runCinemanaWithRecovery(
        original: AndroidDownloadTransfer,
        report: (Long, Long?) -> Unit,
        onMux: (Boolean) -> Unit,
    ): AndroidRustTransfer.PipelineOutput {
        var current = original
        var allowMissingSubtitles = false
        while (isActive(original)) {
            try {
                val onHeaders = { changeVideoPhase(original, CinemanaVideoPhase.Receiving) }
                val onCommitted = { changeVideoPhase(original, CinemanaVideoPhase.Committed) }
                pipelineWorkers.withPermit {
                    AndroidRustTransfer.runCinemana(
                        context, current.item, report, onHeaders, onCommitted, prepareOnly = true,
                        allowMissingSubtitles = allowMissingSubtitles,
                    )
                }?.let { return it }
                onMux(false)
                return muxWorkers.withPermit {
                    checkNotNull(AndroidRustTransfer.runCinemana(
                        context, current.item, report, onHeaders, onCommitted,
                        prepareOnly = false, onMuxStarted = { onMux(true) },
                        allowMissingSubtitles = allowMissingSubtitles,
                    ))
                }
            } catch (error: Exception) {
                if (error is CinemanaPipelineException && error.reason == "subtitle_source" && !allowMissingSubtitles) {
                    val replacement = refreshCinemanaDownloadSource(
                        current.item, listOf(subtitleFingerprint(current.item)), subtitleOnly = true,
                    )
                    if (!isActive(original)) break
                    current = updateActive(original) { transfer ->
                        transfer.copy(item = transfer.item.copy(
                            sourceSubtitles = replacement?.sourceSubtitles ?: transfer.item.sourceSubtitles,
                            cinemanaConverting = false, cinemanaMuxQueued = false,
                        ))
                    } ?: break
                    allowMissingSubtitles = true
                    CinemanaDownloadDiagnostics.record(context, "subtitle_repair_attempt")
                    continue
                }
                val savedBytes = store.get(original.item.fileName)?.item?.downloadedBytes ?: current.item.downloadedBytes
                if (!canReplaceCinemanaSource(error, savedBytes)) throw error
                val source = sourceFingerprint(current.item.sourceUrl)
                val rejected = (current.rejectedSources + source).distinct()
                if (rejected.size > 3) throw unavailableSource()
                val replacement = refreshCinemanaDownloadSource(current.item, rejected, subtitleOnly = false)
                if (!isActive(original)) break
                if (replacement == null) {
                    if (error is CinemanaPipelineException && error.reason == "response") throw error
                    throw unavailableSource()
                }
                current = updateActive(original) {
                    it.copy(
                        item = replacement.copy(
                            downloadedBytes = it.item.downloadedBytes, totalBytes = it.item.totalBytes,
                            cinemanaConverting = false, cinemanaMuxQueued = false,
                        ),
                        rejectedSources = rejected,
                    )
                } ?: break
                CinemanaDownloadDiagnostics.record(context, "transfer_source_replaced")
            }
        }
        throw CancellationException("Download is no longer active")
    }

    private fun lock(fileName: String): Mutex = locks.getOrPut(fileName) { Mutex() }
    private fun workName(transfer: AndroidDownloadTransfer) = "nuvio-download-${transfer.jobId}"

    companion object {
        const val FILE_NAME = "download_file_name"
        const val GENERATION = "download_generation"
        const val JOB_NAMESPACE = "nuvio-downloads"
    }
}

internal enum class CinemanaVideoPhase { Starting, Receiving, Committed }

internal fun orderedCinemanaNext(
    eligible: Collection<AndroidDownloadTransfer>,
    running: Map<String, CinemanaVideoPhase>,
    limit: Int,
): AndroidDownloadTransfer? {
    val active = eligible.mapNotNull { running[it.generation] }
    // Admit one in order, then fill the next slot after its response begins.
    if (CinemanaVideoPhase.Starting in active || active.count { it == CinemanaVideoPhase.Receiving } >= limit) return null
    return eligible.asSequence().filterNot { it.generation in running }.minWithOrNull(
        // A ticket backed off by WorkManager may not launch yet. Do not make
        // it the gate for episodes which can start now.
        compareBy<AndroidDownloadTransfer> { it.item.cinemanaRetrying }
            .thenBy { it.item.seasonNumber ?: Int.MAX_VALUE }
            .thenBy { it.item.episodeNumber ?: Int.MAX_VALUE }
            .thenBy { it.jobId },
    )
}

internal fun shouldRetryAndroidDownload(error: Exception, retries: Int): Boolean =
    retries < 4 && when (error) {
        is DownloadHttpException -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
        is CinemanaPipelineException -> error.recoverable
        is IOException -> true
        else -> false
    }

internal fun canReplaceCinemanaSource(error: Exception, savedBytes: Long): Boolean = when (error) {
    is DownloadHttpException -> savedBytes == 0L && error.statusCode in setOf(401, 403, 404, 410)
    is CinemanaPipelineException -> savedBytes == 0L && error.reason in setOf("non_video_response", "redirect", "source_url")
    else -> false
}

private fun unavailableSource() =
    CinemanaPipelineException("source_unavailable", "No working link for this quality. Retry to check for new links.")

private fun isLegacyInterruptedDownload(message: String?): Boolean =
    message != null && (message.contains("startForegroundService() not allowed") || message in setOf(
        "Could not connect to or read from the Cinemana media server",
        "Cinemana returned an incomplete or invalid download response",
        "Cinemana returned an incomplete download response",
        "A subtitle link failed; the video is retained",
        "This Cinemana download is already active",
        "MKV conversion failed; source video retained for retry",
    ))
