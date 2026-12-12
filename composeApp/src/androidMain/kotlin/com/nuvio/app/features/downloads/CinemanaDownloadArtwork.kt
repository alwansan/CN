package com.nuvio.app.features.downloads

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Covers are keyed by work and episode, so qualities share a cover and restored receipts can find it. */
internal object CinemanaDownloadArtwork {
    private val path = listOf("work", "data", "cn_artwork")
    private const val maxImageSide = 720

    suspend fun restore(
        context: Context,
        items: List<DownloadItem>,
        online: Boolean,
        publish: (List<DownloadItem>) -> Unit,
    ) {
        if (items.isEmpty()) return
        val prepared = withContext(Dispatchers.IO) {
            val storage = CinemanaMediaLibrary.storage(context) ?: return@withContext null
            val folder = attempt { storage.folder(path, create = true) } ?: return@withContext null
            val covers = attempt {
                storage.children(folder).filter { it.name.endsWith(".jpg") && !it.name.startsWith(".") }
                    .associate { it.name to it.uri }.toMutableMap()
            } ?: return@withContext null
            val entries = items.map { item ->
                val work = key(item.parentMetaType, item.parentMetaId)
                val episode = key(item.parentMetaId, item.videoId)
                CoverEntry(item, "work-$work.jpg", "episode-$episode.jpg", "frame-$episode.jpg")
            }
            CoverDirectory(storage, folder, entries, covers)
        } ?: return
        val (storage, folder, entries, covers) = prepared
        publish(entries.map { it.resolve(covers) })
        val metadata = mutableMapOf<Pair<String, String>, MetaDetails?>()
        for (entry in entries) {
            val hydrated = withContext(Dispatchers.IO) {
                ensureActive()
                val item = entry.item
                suspend fun save(name: String, urls: List<String?>) {
                    if (name in covers) return
                    for (url in urls.filterNotNull().distinct()) {
                        val bitmap = readImage(context, url, online) ?: continue
                        val uri = saveImage(storage, folder, name, bitmap)
                        if (uri != null) {
                            covers[name] = uri
                            return
                        }
                    }
                }
                save(entry.poster, listOf(item.poster, item.background))
                if (item.isEpisode) save(entry.episode, listOf(item.episodeThumbnail))
                if (entry.episode !in covers && entry.poster !in covers && entry.frame !in covers) {
                    videoFrame(context, item.localFileUri)?.let { bitmap ->
                        try {
                            saveImage(storage, folder, entry.frame, bitmap)?.let {
                                covers[entry.frame] = it
                                val fallback = entry.resolve(covers)
                                withContext(Dispatchers.Main) { publish(listOf(fallback)) }
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                if (online && (entry.poster !in covers || (item.isEpisode && entry.episode !in covers))) {
                    val work = item.parentMetaType to item.parentMetaId
                    val meta = if (work in metadata) metadata[work] else withTimeoutOrNull(12_000L) {
                        attempt {
                            if (item.parentMetaType == "series") loadCinemanaEpisodeArtwork(item.parentMetaId)
                            else MetaDetailsRepository.fetch(item.parentMetaType, item.parentMetaId)
                        }
                    }.also { metadata[work] = it }
                    save(entry.poster, listOf(meta?.poster, meta?.background))
                    if (item.isEpisode) save(entry.episode, item.copy(episodeThumbnail = null).downloadArtwork(meta)
                        .filterNot { it == item.poster || it == item.background })
                }
                entry.resolve(covers)
            }
            if (hydrated != entry.item) publish(listOf(hydrated))
        }
    }

    private data class CoverDirectory(
        val storage: CinemanaDocuments,
        val folder: Uri,
        val entries: List<CoverEntry>,
        val covers: MutableMap<String, Uri>,
    )

    private data class CoverEntry(val item: DownloadItem, val poster: String, val episode: String, val frame: String) {
        fun resolve(covers: Map<String, Uri>): DownloadItem = item.copy(
            localPoster = covers[poster]?.toString(),
            localEpisodeThumbnail = covers[episode]?.toString(),
            localFrame = covers[frame]?.toString(),
        )
    }

    private fun key(parent: String, id: String) = MessageDigest.getInstance("SHA-256")
        .digest("$parent/$id".encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun saveImage(
        storage: CinemanaDocuments,
        folder: Uri,
        name: String,
        bitmap: Bitmap,
    ): Uri? = attempt {
        storage.find(folder, name)?.let { return it.uri }
        val pending = ".part-$name"
        storage.find(folder, pending)?.let { storage.delete(it.uri) }
        val staging = storage.createFile(folder, "image/jpeg", pending)
        try {
            checkNotNull(storage.resolver.openOutputStream(staging, "wt")).use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it))
            }
            storage.rename(staging, name)
        } finally {
            storage.find(folder, pending)?.let { storage.delete(it.uri) }
        }
    }

    private suspend fun readImage(context: Context, url: String, online: Boolean): Bitmap? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        return withTimeoutOrNull(5_000L) {
            attempt {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(maxImageSide)
                    .scale(Scale.FIT)
                    .allowHardware(false)
                    .diskCachePolicy(CachePolicy.READ_ONLY)
                    .memoryCachePolicy(CachePolicy.READ_ONLY)
                    .apply { if (!online) networkCachePolicy(CachePolicy.DISABLED) }
                    .build()
                val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
                result?.image?.toBitmap()
            }
        }
    }

    private suspend fun videoFrame(context: Context, value: String?): Bitmap? {
        val uri = value?.let(Uri::parse) ?: return null
        if (uri.scheme != "content" && uri.scheme != "file") return null
        return ffmpegVideoFrame(context, uri) ?: attempt { platformVideoFrame(context, uri) }
    }

    private fun platformVideoFrame(context: Context, uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: return null
            val timeUs = durationMs.coerceIn(0L, 300_000L) * 100L
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxImageSide, 540)
            } else retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally {
            retriever.release()
        }
    }

    private suspend fun ffmpegVideoFrame(context: Context, uri: Uri): Bitmap? {
        val source = uri.path?.takeIf { uri.scheme == "file" && File(it).canRead() } ?: return null
        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libcn_ffmpeg.so")
        if (!ffmpeg.canExecute()) return null
        return withTimeoutOrNull(12_000L) {
            attempt {
                val output = File.createTempFile("cn-frame-", ".jpg", context.cacheDir)
                try {
                    val process = ProcessBuilder(
                        ffmpeg.path, "-nostdin", "-v", "error", "-y", "-threads", "1", "-ss", "5", "-i", source,
                        "-map", "0:v:0", "-frames:v", "1", "-filter_threads", "1",
                        "-vf", "scale=$maxImageSide:$maxImageSide:force_original_aspect_ratio=decrease",
                        "-c:v", "mjpeg", "-q:v", "4", "-f", "image2", "-update", "1", output.path,
                    ).redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
                    try {
                        if (runInterruptible { process.waitFor() } == 0 && output.length() in 1L..(2 * 1024 * 1024L)) {
                            BitmapFactory.decodeFile(output.path)
                        } else null
                    } finally {
                        process.destroy()
                    }
                } finally {
                    output.delete()
                }
            }
        }
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
}
