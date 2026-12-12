package com.nuvio.app.features.downloads

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.core.storage.LocalProfileFolder
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import java.io.File
import java.net.URI

internal actual object DownloadsPlatformDownloader {
    private var appContext: Context? = null
    private var downloadScheduler: AndroidDownloadScheduler? = null
    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun initialize(context: Context) {
        scheduler(context).recoverInterruptedCinemana()
    }

    @Composable
    internal fun RestoreCinemanaDownloads(verifyBytes: Boolean) {
        val context = appContext ?: return
        val activity = LocalActivity.current
        val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
        val profile = profiles.activeProfile?.profileIndex ?: return
        LaunchedEffect(profile, verifyBytes) {
            val location = CinemanaMediaLibrary.location(context) ?: return@LaunchedEffect
            val imported = withContext(Dispatchers.IO) {
                val restored = runCatching {
                    if (location == CinemanaStorage.location) CinemanaMediaLibrary.select(context, location)
                    LocalProfileFolder.enableForDownloads(context, location)
                }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                CinemanaDownloadDiagnostics.record(context, "storage_available")
                restored.getOrDefault(false)
            }
            if (imported && activity != null) {
                activity.recreate()
                return@LaunchedEffect
            }
            refreshCinemanaLibrary(context, verifyBytes = verifyBytes, importCp = verifyBytes || location == CinemanaStorage.location)
        }
        LaunchedEffect(profile, verifyBytes) {
            val downloads = DownloadsRepository.uiState.map { state ->
                state.completedItems.filter { it.isPlayable && it.isCinemanaTransfer && it.cinemanaProfile == profile }
                    .map { it.copy(localPoster = null, localEpisodeThumbnail = null, localFrame = null) }
            }.distinctUntilChanged()
            val network = NetworkStatusRepository.uiState.map { it.condition != NetworkCondition.NoInternet }.distinctUntilChanged()
            combine(downloads, network, CinemanaMediaLibrary.storageChanges) { items, online, _ -> items to online }
                .collectLatest { (items, online) ->
                    CinemanaDownloadArtwork.restore(context, items, online) { covers ->
                        if (profile == ProfileRepository.activeProfileId) DownloadsRepository.updatePortableArtwork(covers)
                    }
                }
        }
    }

    internal suspend fun refreshCinemanaLibrary(
        context: Context,
        verifyBytes: Boolean,
        importCp: Boolean = false,
    ) {
        val profile = ProfileRepository.activeProfileId
        val items = withContext(Dispatchers.IO) {
            if (importCp) downloadScheduler?.publishPendingCinemana(profile)
            runCatching { CinemanaMediaLibrary.restore(context, profile, verifyBytes) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrDefault(emptyList())
        }
        if (profile != ProfileRepository.activeProfileId) return
        DownloadsRepository.mergePortableDownloads(items)
        if (importCp) {
            val legacy = withContext(Dispatchers.IO) {
                val selected = CinemanaMediaLibrary.storage(context) ?: return@withContext null
                runCatching { CinemanaCpImport.read(context, selected, profile) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
            }
            if (legacy != null && profile == ProfileRepository.activeProfileId) {
                DownloadsRepository.mergePortableDownloads(legacy.downloads)
                WatchProgressRepository.applyExternalProgress(legacy.progress)
            }
        }
    }

    @Synchronized
    internal fun scheduler(context: Context): AndroidDownloadScheduler {
        appContext = context.applicationContext
        return downloadScheduler ?: AndroidDownloadScheduler(context.applicationContext).also {
            CinemanaDownloadLimits.initialize(context.applicationContext)
            downloadScheduler = it
        }
    }

    internal fun managedTransfers(): List<AndroidDownloadTransfer> =
        downloadScheduler?.store?.transfers?.value?.values?.toList().orEmpty()

    internal fun findManagedCinemana(profile: Int, metaId: String, videoId: String, season: Int?, episode: Int?): DownloadItem? =
        downloadScheduler?.store?.transfers?.value?.values?.firstOrNull { transfer ->
            val item = transfer.item
            item.cinemanaProfile == profile && item.matchesCinemanaEntry(metaId, videoId, season, episode)
        }?.item

    actual fun restoreItem(item: DownloadItem): DownloadItem = downloadScheduler?.restore(item)
        ?: if (item.status == DownloadStatus.Downloading) item.copy(status = DownloadStatus.Paused) else item

    actual fun start(
        request: DownloadPlatformRequest,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onSuccess: (localFileUri: String, totalBytes: Long?) -> Unit,
        onFailure: (message: String) -> Unit,
        onPaused: () -> Unit,
    ): DownloadsTaskHandle {
        val scheduler = checkNotNull(downloadScheduler) { "Downloads are not initialized" }
        val transfer = scheduler.enqueue(request.item)
        val observer = observerScope.launch {
            scheduler.store.transfers.map { it[request.destinationFileName] }
                .distinctUntilChanged()
                .takeWhile { current ->
                    if (current == null || current.generation != transfer.generation) return@takeWhile false
                    val item = current.item
                    DownloadsRepository.updateCinemanaDownloadPresentation(item)
                    when (item.status) {
                        DownloadStatus.Downloading -> onProgress(item.downloadedBytes, item.totalBytes)
                        DownloadStatus.Completed -> onSuccess(checkNotNull(item.localFileUri), item.totalBytes)
                        DownloadStatus.Failed -> onFailure(item.errorMessage ?: "Download failed")
                        DownloadStatus.Paused -> onPaused()
                    }
                    item.status == DownloadStatus.Downloading
                }.collect()
        }
        return object : DownloadsTaskHandle {
            override fun cancel() {
                observer.cancel()
                if (scheduler.store.get(request.destinationFileName)?.generation == transfer.generation) {
                    scheduler.pause(request.destinationFileName)
                }
            }
        }
    }

    actual fun removeFile(localFileUri: String?): Boolean {
        if (localFileUri.isNullOrBlank()) return false
        val path = localFileUri.toLocalFileOrNull()?.path
        val sharedFile = path != null && listOf(CinemanaStorage.location, CinemanaStorage.legacyLocation)
            .any { path.startsWith(checkNotNull(it.path) + File.separator) }
        val context = appContext
        if (context != null && (localFileUri.startsWith("content://") || sharedFile)) {
            if (DownloadsRepository.uiState.value.items.any { it.id.startsWith("cp-") && it.localFileUri == localFileUri }) {
                return CinemanaCpImport.hide(context, localFileUri)
            }
            val profile = ProfileRepository.activeProfileId
            observerScope.launch(Dispatchers.IO) {
                if (!CinemanaMediaLibrary.delete(context, localFileUri)) {
                    CinemanaMediaLibrary.restore(context, profile, verifyBytes = false)
                    CinemanaMediaLibrary.delete(context, localFileUri)
                }
            }
            return true
        }
        val file = localFileUri.toLocalFileOrNull() ?: return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    actual fun removePartialFile(destinationFileName: String): Boolean {
        val scheduler = downloadScheduler ?: return false
        scheduler.remove(destinationFileName)
        return true
    }

    actual suspend fun deleteDownloadFiles(item: DownloadItem): Boolean = withContext(Dispatchers.IO) {
        val context = appContext ?: return@withContext false
        if (item.id.startsWith("cp-")) {
            val storage = CinemanaMediaLibrary.storage(context) ?: return@withContext false
            return@withContext CinemanaCpImport.delete(storage, item)
        }
        val scheduler = downloadScheduler ?: return@withContext false
        scheduler.deleteFiles(item) { current ->
            val value = current.localFileUri ?: item.localFileUri
            val local = value?.toLocalFileOrNull()?.absoluteFile
            val directShared = local != null && listOf(CinemanaStorage.location, CinemanaStorage.legacyLocation)
                .any { local.path.startsWith(checkNotNull(it.path) + File.separator) }
            if (value != null && (value.startsWith("content://") || directShared)) {
                CinemanaMediaLibrary.delete(context, value, current) || run {
                    val profile = current.cinemanaProfile ?: return@deleteFiles false
                    CinemanaMediaLibrary.restore(context, profile, verifyBytes = false)
                    CinemanaMediaLibrary.delete(context, value, current)
                }
            } else {
                val file = local ?: File(scheduler.directory, current.fileName)
                if (file == File(scheduler.directory, current.fileName)) {
                    val expected = File(scheduler.directory.canonicalFile, current.fileName)
                    file.canonicalFile == expected && (!file.exists() || file.delete())
                } else {
                    val root = File(context.filesDir, "Cinemana")
                    val parts = current.cinemanaOutput?.relativePath?.split('/').orEmpty()
                    if (parts.size !in 2..3 || parts.first().equals("work", true) ||
                        parts.any { !CinemanaDocuments.validComponent(it) } ||
                        file.canonicalFile != File(root.canonicalFile, parts.joinToString("/"))
                    ) {
                        return@deleteFiles false
                    }
                    if (file.exists() && !file.delete()) return@deleteFiles false
                    var parent = file.canonicalFile.parentFile
                    val canonicalRoot = root.canonicalFile
                    while (parent != null && parent != canonicalRoot && parent.delete()) parent = parent.parentFile
                    true
                }
            }
        }
    }

    actual fun resolveLocalFileUri(localFileUri: String?, destinationFileName: String, requireReadable: Boolean): String? {
        if (localFileUri?.startsWith("content://") == true) {
            val context = appContext ?: return null
            val uri = CinemanaMediaLibrary.playableUri(context, localFileUri) ?: return null
            if (!requireReadable) return uri
            return runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { uri }
            }.getOrNull()
        }
        localFileUri
            ?.toLocalFileOrNull()
            ?.takeIf { if (requireReadable) it.isFile && it.canRead() else it.exists() }
            ?.let { return it.toURI().toString() }

        val context = appContext ?: return null
        val fileName = destinationFileName.trim().takeIf { it.isNotBlank() }
            ?: localFileUri
                ?.toLocalFileOrNull()
                ?.name
                ?.takeIf { it.isNotBlank() }
            ?: return null
        val downloadsDir = File(context.filesDir, "downloads")
        val localFile = File(downloadsDir, fileName)
        return localFile.takeIf { if (requireReadable) it.isFile && it.canRead() else it.exists() }?.toURI()?.toString()
    }

    actual fun readLocalVideoHeight(localFileUri: String): Int? {
        val context = appContext ?: return null
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(localFileUri))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()?.takeIf { it > 0 }
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    actual fun openDownloadsDirectory(): Boolean {
        val context = appContext ?: return false
        if (CinemanaStorage.allowed(context) && CinemanaStorage.root.isDirectory) {
            val root = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/cn")
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(root, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(view) }.isSuccess) return true
        }
        val downloadsDir = File(context.filesDir, "downloads").apply { mkdirs() }
        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                downloadsDir,
            )
        }.getOrNull() ?: return false

        val intents = listOf(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "resource/folder")
            },
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "vnd.android.document/directory")
            },
            Intent(Intent.ACTION_VIEW).apply {
                data = uri
            },
        )

        return intents.any { intent ->
            intent.addCategory(Intent.CATEGORY_DEFAULT)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)

            runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}

private fun String.toLocalFileOrNull(): File? {
    return runCatching {
        if (startsWith("file:")) {
            File(URI(this))
        } else {
            File(this)
        }
    }.getOrNull()
}
