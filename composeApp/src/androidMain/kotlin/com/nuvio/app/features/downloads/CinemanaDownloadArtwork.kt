package com.nuvio.app.features.downloads

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.core.storage.readBounded
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Covers are keyed by work and episode, so qualities share a cover and restored receipts can find it. */
internal object CinemanaDownloadArtwork {
    private val path = listOf("work", "data", "cn_artwork")
    private const val maxImageBytes = 6 * 1024 * 1024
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
                storage.children(folder).filter { it.name.endsWith(".jpg") }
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
                if (online && (entry.poster !in covers || (item.isEpisode && entry.episode !in covers))) {
                    fun save(name: String, urls: List<String?>) {
                        if (name in covers) return
                        for (url in urls.filterNotNull().distinct()) {
                            val uri = saveImage(storage, folder, name) { readImage(url) }
                            if (uri != null) {
                                covers[name] = uri
                                return
                            }
                        }
                    }
                    save(entry.poster, listOf(item.poster, item.background))
                    if (item.isEpisode) save(entry.episode, listOf(item.episodeThumbnail))
                    if (entry.poster !in covers || (item.isEpisode && entry.episode !in covers)) {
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
                }
                if (entry.episode !in covers && entry.poster !in covers && entry.frame !in covers) {
                    saveImage(storage, folder, entry.frame) { videoFrame(context, item.localFileUri) }
                        ?.let { covers[entry.frame] = it }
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

    private inline fun saveImage(
        storage: CinemanaDocuments,
        folder: Uri,
        name: String,
        load: () -> Bitmap?,
    ): Uri? = attempt {
        storage.find(folder, name)?.let { return it.uri }
        val bitmap = load() ?: return null
        try {
            val pending = ".$name.part"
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
        } finally {
            bitmap.recycle()
        }
    }

    private fun readImage(value: String): Bitmap? {
        val url = URL(value)
        if (url.protocol != "https" && url.protocol != "http") return null
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            if (connection.responseCode !in 200..299 || connection.contentLength > maxImageBytes) return null
            val bytes = connection.inputStream.use { it.readBounded(maxImageBytes) }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxImageSide) {
                options.inSampleSize *= 2
            }
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            connection.disconnect()
        }
    }

    private fun videoFrame(context: Context, value: String?): Bitmap? {
        val uri = value?.let(Uri::parse) ?: return null
        if (uri.scheme != "content" && uri.scheme != "file") return null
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

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
}
