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
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.core.storage.CinemanaStorage
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool

internal class AndroidDownloadScheduler(val context: Context) {
    val store = AndroidDownloadStore(File(context.filesDir, "download-transfers"))
    val directory = File(context.filesDir, "downloads")
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun enqueue(item: DownloadItem): AndroidDownloadTransfer {
        val previous = store.get(item.fileName)
        val transfer = store.begin(item)
        val existing = previous?.generation == transfer.generation
        try {
            val recoveringCinemana = if (existing && Build.VERSION.SDK_INT >= 34) {
                if (item.providerAddonId != CINEMANA_STREAM_ADDON_ID ||
                    jobScheduler().getPendingJob(transfer.jobId) != null
                ) return transfer
                // A force stop may remove the UIDT job. On reopening, keep the
                // original generation and recover through a unique network-constrained worker.
                true
            } else false
            if (Build.VERSION.SDK_INT >= 34 && !recoveringCinemana && !AndroidRustTransfer.supportsPipeline(context, item)) {
                check(jobScheduler().schedule(buildJob(transfer)) == JobScheduler.RESULT_SUCCESS) {
                    "Android could not start the download. Open the app and try again."
                }
            } else {
                enqueueWorker(transfer, keepExisting = existing)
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
        if (Build.VERSION.SDK_INT < 34) return
        cleanupScope.launch {
            for (transfer in store.transfers.value.values) {
                if (transfer.item.providerAddonId != CINEMANA_STREAM_ADDON_ID || !isActive(transfer)) continue
                try {
                    if (jobScheduler().getPendingJob(transfer.jobId) == null) {
                        enqueueWorker(transfer, keepExisting = true)
                    }
                } catch (error: Exception) {
                    fail(transfer, error)
                    notifyCurrent(transfer.item.fileName)
                }
            }
        }
    }

    private fun enqueueWorker(transfer: AndroidDownloadTransfer, keepExisting: Boolean) {
        val work = OneTimeWorkRequestBuilder<DownloadsTransferWorker>()
            .setInputData(workDataOf(FILE_NAME to transfer.item.fileName, GENERATION to transfer.generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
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
        paused?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    fun remove(fileName: String) {
        val transfer = store.get(fileName)
        store.remove(fileName)
        transfer?.let(::cancelScheduled)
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

    private fun cancelScheduled(transfer: AndroidDownloadTransfer) {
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
                        updateActive(transfer) {
                            it.copy(item = it.item.copy(downloadedBytes = bytes, totalBytes = total))
                        }?.let(onProgress)
                    }
                }
                val onMux: () -> Unit = {
                    updateActive(transfer) { it.copy(item = it.item.copy(cinemanaConverting = true)) }?.let(onProgress)
                }
                updateActive(transfer) { it.copy(item = it.item.copy(cinemanaConverting = false)) }
                val output = try {
                    AndroidRustTransfer.runCinemana(context, transfer.item, report, onMux)
                } catch (failure: DownloadHttpException) {
                    if (failure.statusCode !in setOf(401, 403, 404, 410)) throw failure
                    val refreshed = refreshCinemanaDownloadSource(transfer.item) ?: throw failure
                    if (!isActive(transfer)) return@withLock false
                    updateActive(transfer) { current ->
                        current.copy(item = current.item.copy(
                            sourceUrl = refreshed.sourceUrl,
                            sourceHeaders = refreshed.sourceHeaders,
                            sourceSubtitles = refreshed.sourceSubtitles,
                        ))
                    }
                    AndroidRustTransfer.runCinemana(context, refreshed, report, onMux)
                }
                currentCoroutineContext().ensureActive()
                if (!isActive(transfer)) return@withLock false
                val shared = try {
                    CinemanaMediaLibrary.publish(context, transfer.item, output)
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
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            val retry = shouldRetryAndroidDownload(error, transfer.retryCount)
            if (cinemana) {
                val reason = when (error) {
                    is DownloadHttpException -> "http_${error.statusCode}"
                    is CinemanaPipelineException -> error.reason
                    else -> "android_download_error"
                }
                val phase = if (retry) "transfer_retry" else "transfer_failed"
                CinemanaDownloadDiagnostics.record(context, "${phase}_$reason")
            }
            if (retry) updateActive(transfer) { it.copy(retryCount = it.retryCount + 1) }
            else fail(transfer, error)
            retry
        } finally {
            if (network != null) withContext(NonCancellable + Dispatchers.IO) { client.connectionPool.evictAll() }
        }
    }

    fun isActive(transfer: AndroidDownloadTransfer): Boolean = store.get(transfer.item.fileName)?.let {
        it.generation == transfer.generation && it.item.status == DownloadStatus.Downloading
    } == true

    fun fail(transfer: AndroidDownloadTransfer, error: Exception) {
        updateActive(transfer) {
            it.copy(item = it.item.copy(status = DownloadStatus.Failed, errorMessage = error.message ?: "Download failed"))
        }
    }

    fun notifyCurrent(fileName: String) {
        store.get(fileName)?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    private fun updateActive(
        transfer: AndroidDownloadTransfer,
        update: (AndroidDownloadTransfer) -> AndroidDownloadTransfer,
    ): AndroidDownloadTransfer? = store.update(transfer.item.fileName, transfer.generation) {
        if (it.item.status == DownloadStatus.Downloading) {
            update(it).let { changed -> changed.copy(item = changed.item.copy(updatedAtEpochMs = System.currentTimeMillis())) }
        } else it
    }

    private fun lock(fileName: String): Mutex = locks.getOrPut(fileName) { Mutex() }
    private fun workName(transfer: AndroidDownloadTransfer) = "nuvio-download-${transfer.jobId}"

    companion object {
        const val FILE_NAME = "download_file_name"
        const val GENERATION = "download_generation"
        const val JOB_NAMESPACE = "nuvio-downloads"
    }
}

internal fun shouldRetryAndroidDownload(error: Exception, retries: Int): Boolean =
    retries < 4 && when (error) {
        is DownloadHttpException -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
        is IOException -> true
        else -> false
    }
