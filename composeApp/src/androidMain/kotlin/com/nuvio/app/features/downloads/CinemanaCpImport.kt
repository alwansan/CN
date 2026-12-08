package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.coroutineContext

/** Import verified CP media from the selected folder. Explicit deletion is limited to matching media. */
internal object CinemanaCpImport {
    private const val archiveLimit = 64 * 1024 * 1024 + 44
    private val numericId = Regex("[1-9][0-9]*")
    private val ebml = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte())
    private val json = Json { ignoreUnknownKeys = true }

    data class Imported(val downloads: List<DownloadItem>, val progress: List<WatchProgressEntry>)

    suspend fun read(context: Context, storage: CinemanaDocuments, profile: Int): Imported {
        val data = storage.folder(listOf("work", "data"), create = false)
        val library = decodeLatestValid(storage, data, "library.v1.bin") ?: return Imported(emptyList(), emptyList())
        val watch = decodeLatestValid(storage, data, "watch.v1.bin")
        val proofFolder = storage.folder(listOf("work", "data", "mkv-proofs"), create = false)
        val proofs = storage.children(proofFolder)
            .filter { it.name.matches(Regex("[a-zA-Z0-9]{10,64}\\.path")) }
            .mapNotNull { entry ->
                coroutineContext.ensureActive()
                readBounded(storage, entry.uri, 4096)?.decodeToString()?.lineSequence()?.firstOrNull()
                    ?.substringAfter("/Cinemana/", "")?.takeIf(String::isNotBlank)
            }.groupingBy { it }.eachCount()

        val accepted = buildList {
            for (episode in library.episodes) {
                coroutineContext.ensureActive()
                if (proofs[episode.relativeMkv] != 1) continue
                val item = try {
                    download(storage, episode, profile)
                } catch (_: IOException) {
                    null
                } ?: continue
                if (!hidden(context, item.localFileUri.orEmpty())) add(episode to item)
            }
        }.groupBy { it.first.relativeMkv }.values.mapNotNull { it.singleOrNull() }

        val byPath = accepted.associate { it.first.relativeMkv to it.second }
        val byEpisode = accepted.groupBy { it.first.episodeId }
        val progress = (library.history + watch?.history.orEmpty())
            .groupBy { it.entryId }
            .values.mapNotNull { entries -> entries.maxByOrNull { it.updatedMs } }
            .mapNotNull { entry ->
                val media = if (entry.relativeMkv != null) byPath[entry.relativeMkv]
                    else byEpisode[entry.entryId]?.singleOrNull()?.second
                if (media == null || entry.durationMs <= 0 || entry.positionMs !in 1..entry.durationMs) {
                    return@mapNotNull null
                }
                WatchProgressEntry(
                    contentType = media.contentType, parentMetaId = media.parentMetaId,
                    parentMetaType = media.parentMetaType, videoId = media.videoId, title = media.title,
                    seasonNumber = media.seasonNumber, episodeNumber = media.episodeNumber,
                    lastPositionMs = entry.positionMs, durationMs = entry.durationMs,
                    lastUpdatedEpochMs = entry.updatedMs, providerName = media.providerName,
                    providerAddonId = media.providerAddonId,
                )
            }
        return Imported(accepted.map { it.second }, progress)
    }

    fun hide(context: Context, uri: String): Boolean =
        context.getSharedPreferences("cn_hidden_legacy_media", Context.MODE_PRIVATE)
            .edit().putBoolean(key(uri), true).commit()

    fun delete(storage: CinemanaDocuments, item: DownloadItem): Boolean {
        val data = storage.folder(listOf("work", "data"), create = false)
        val archive = decodeLatestValid(storage, data, "library.v1.bin") ?: return false
        val source = archive.episodes.singleOrNull {
            item.id == "cp-${key("${it.workId}/${it.episodeId}/${it.quality}/${it.relativeMkv}")}"
        } ?: return false
        val verified = download(storage, source, item.cinemanaProfile ?: return false) ?: return false
        if (verified.localFileUri != item.localFileUri) return false
        if (!storage.delete(Uri.parse(verified.localFileUri ?: return false))) return false
        runCatching { storage.pruneEmptyMediaFolders(source.relativeMkv.split('/').dropLast(1)) }
        return true
    }

    private fun hidden(context: Context, uri: String): Boolean =
        context.getSharedPreferences("cn_hidden_legacy_media", Context.MODE_PRIVATE).getBoolean(key(uri), false)

    private fun download(storage: CinemanaDocuments, source: Episode, profile: Int): DownloadItem? {
        val bytes = source.sizeBytes?.takeIf { it > 1024 } ?: return null
        if (!source.workId.matches(numericId) || !source.episodeId.matches(numericId)) return null
        val parts = source.relativeMkv.split('/')
        if (parts.size !in 2..3 || parts.first().equals("work", true) ||
            parts.any { !CinemanaDocuments.validComponent(it) }) return null
        val folder = storage.folder(parts.dropLast(1), create = false)
        val media = storage.find(folder, parts.last()) ?: return null
        if (storage.resolver.openFileDescriptor(media.uri, "r")?.use { it.statSize } != bytes) return null
        val header = storage.resolver.openInputStream(media.uri)?.use { input -> ByteArray(4) { input.read().toByte() } }
        if (header?.contentEquals(ebml) != true) return null
        val type = if (source.workId == source.episodeId && source.episodeNumber == null) "movie" else "series"
        val stable = key("${source.workId}/${source.episodeId}/${source.quality}/${source.relativeMkv}")
        return DownloadItem(
            id = "cp-$stable",
            contentType = type, parentMetaId = "alwan.cinemana:${source.workId}", parentMetaType = type,
            videoId = "alwan.cinemana:${source.episodeId}", title = source.title,
            seasonNumber = source.season, episodeNumber = source.episodeNumber,
            streamTitle = source.quality, providerName = "Cinemana", providerAddonId = CINEMANA_STREAM_ADDON_ID,
            sourceUrl = "", localFileUri = media.uri.toString(), fileName = "cp-$stable.mkv",
            status = DownloadStatus.Completed, downloadedBytes = bytes, totalBytes = bytes,
            createdAtEpochMs = 0L, updatedAtEpochMs = 0L, cinemanaProfile = profile,
            cinemanaVariantKey = "cp:$stable",
        )
    }

    private fun decodeLatestValid(storage: CinemanaDocuments, dir: Uri, name: String): Archive? =
        decode(storage, dir, name) ?: decode(storage, dir, "$name.previous")

    private fun decode(storage: CinemanaDocuments, dir: Uri, name: String): Archive? {
        val file = storage.find(dir, name) ?: return null
        val bytes = readBounded(storage, file.uri, archiveLimit) ?: return null
        return AndroidRustTransfer.decodeCpArchive(bytes)?.let { json.decodeFromString<Archive>(it) }
    }

    private fun readBounded(storage: CinemanaDocuments, uri: Uri, limit: Int): ByteArray? =
        try {
            storage.resolver.openInputStream(uri)?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var remaining = limit
                while (remaining > 0) {
                    val length = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (length < 0) return@use output.toByteArray()
                    output.write(buffer, 0, length)
                    remaining -= length
                }
                output.toByteArray().takeIf { input.read() == -1 }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            null
        }

    private fun key(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    @Serializable
    private data class Archive(val episodes: List<Episode>, val history: List<Watch>)

    @Serializable
    private data class Episode(
        @SerialName("work_id") val workId: String,
        @SerialName("episode_id") val episodeId: String,
        val title: String,
        val season: Int?,
        @SerialName("episode_number") val episodeNumber: Int?,
        val quality: String,
        @SerialName("relative_mkv") val relativeMkv: String,
        @SerialName("size_bytes") val sizeBytes: Long?,
    )

    @Serializable
    private data class Watch(
        @SerialName("entry_id") val entryId: String,
        @SerialName("position_ms") val positionMs: Long,
        @SerialName("duration_ms") val durationMs: Long,
        @SerialName("updated_ms") val updatedMs: Long,
        @SerialName("relative_mkv") val relativeMkv: String?,
    )
}
