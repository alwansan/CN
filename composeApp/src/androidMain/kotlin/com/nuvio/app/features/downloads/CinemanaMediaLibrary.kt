package com.nuvio.app.features.downloads

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.core.storage.LocalProfileFolder
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Publishes complete Rust output to shared storage; a receipt under work/data is the commit marker. */
internal object CinemanaMediaLibrary {
    private const val PREFS = "cn_cinemana_media_folder"
    private const val ROOT = "tree_uri"
    private const val FOLDER_SELECTED = "scoped_cn_folder_selected"
    private const val INDEX_LIMIT = 256 * 1024
    private val indexParts = listOf("work", "data", "cn_library")
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val paths = ConcurrentHashMap<String, IndexedMedia>()
    private val storageRevision = MutableStateFlow(0L)
    val storageChanges = storageRevision.asStateFlow()

    @Serializable
    private data class Record(
        val item: DownloadItem,
        val relativePath: String,
        val receipt: AndroidRustTransfer.PipelineReceipt,
        val schema: Int = 1,
    )

    private data class IndexedMedia(val uri: Uri, val recordUri: Uri, val record: Record)

    fun playableUri(context: Context, value: String): String? {
        val uri = Uri.parse(value)
        val tree = tree(context) ?: return null
        if (!granted(context, tree) || uri.authority != tree.authority || !DocumentsContract.isDocumentUri(context, uri)) return null
        return runCatching {
            value.takeIf { DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(tree) }
        }.getOrNull()
    }

    suspend fun select(context: Context, location: Uri) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val direct = location == CinemanaStorage.location
        if (direct) {
            check(CinemanaStorage.allowed(context))
        } else {
            require(DocumentsContract.isTreeUri(location))
            resolver.takePersistableUriPermission(location, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        lock.withLock {
            val storage = CinemanaDocuments(resolver, location)
            storage.folder(indexParts, create = true)
            if (direct) {
                val work = storage.folder(listOf("work"), create = true)
                if (storage.find(work, ".nomedia") == null) storage.createFile(work, "application/octet-stream", ".nomedia")
            }
            storage.folder(listOf("work", "data", "local-account"), create = true)
            storage.logFolder()
            if (!direct) {
                check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(ROOT, location.toString()).putBoolean(FOLDER_SELECTED, true).commit())
            }
            paths.clear()
            storageRevision.update { it + 1 }
        }
    }

    suspend fun restore(context: Context, profile: Int, verifyBytes: Boolean): List<DownloadItem> =
        withContext(Dispatchers.IO) {
            buildList<DownloadItem> {
                for (root in listOfNotNull(location(context), legacyLocation(context), grantedTree(context)).distinct()) {
                    val selected = CinemanaDocuments(context.contentResolver, root, readLegacy = true)
                    val entries = try {
                        selected.children(selected.folder(indexParts, create = false))
                    } catch (_: IOException) {
                        continue
                    } catch (_: SecurityException) {
                        continue
                    }
                    for (entry in entries) {
                        ensureActive()
                        if (!entry.name.matches(Regex("[a-f0-9]{64}\\.json"))) continue
                        val indexed = read(selected, entry.uri, verifyBytes, profile) ?: continue
                        if (entry.name != nameFor(indexed.record.item.id)) continue
                        paths[indexed.uri.toString()] = indexed
                        add(indexed.record.item.copy(localFileUri = indexed.uri.toString()))
                    }
                }
            }.distinctBy { it.id }
        }

    suspend fun previous(context: Context, item: DownloadItem): DownloadItem? = withContext(Dispatchers.IO) {
        val selected = storage(context) ?: return@withContext null
        val folder = try {
            selected.folder(indexParts, create = false)
        } catch (_: IOException) {
            return@withContext null
        }
        val entry = selected.find(folder, nameFor(item.id)) ?: return@withContext null
        val indexed = read(selected, entry.uri, verifyBytes = false) ?: return@withContext null
        if (!sameDownload(item, indexed.record.item)) return@withContext null
        paths[indexed.uri.toString()] = indexed
        indexed.record.item.copy(localFileUri = indexed.uri.toString())
    }

    suspend fun publish(
        context: Context,
        item: DownloadItem,
        output: AndroidRustTransfer.PipelineOutput,
    ): String? = withContext(Dispatchers.IO) {
        val selected = storage(context) ?: return@withContext null
        lock.withLock {
            val parts = components(output.relativePath)
            val index = selected.folder(indexParts, create = true)
            val folder = selected.folder(parts.dropLast(1), create = true)
            val name = parts.last()
            val reply = selected.find(index, nameFor(item.id))
            if (reply != null) {
                val existing = read(selected, reply.uri, verifyBytes = false)
                if (existing != null && sameDownload(item, existing.record.item) && existing.record.receipt == output.receipt) {
                    paths[existing.uri.toString()] = existing
                    return@withLock existing.uri.toString()
                }
                if (existing != null) throw IOException("Different media already uses this library entry")
                selected.delete(reply.uri)
            }
            val existing = selected.find(folder, name)
            val finalUri = if (existing != null) {
                if (!matches(selected, existing.uri, output.receipt, verifyBytes = true)) {
                    throw IOException("The requested Cinemana output already exists")
                }
                existing.uri
            } else {
                val stagingName = ".cn-${nameFor(item.id).removeSuffix(".json")}.part"
                selected.find(folder, stagingName)?.let {
                    selected.delete(it.uri)
                }
                val staged = selected.createFile(folder, "application/octet-stream", stagingName)
                try {
                    val source = File(output.path)
                    if (source.length() != output.receipt.bytes) throw IOException("Rust output length changed")
                    checkNotNull(selected.resolver.openOutputStream(staged, "wt")).use { out ->
                        source.inputStream().use { input ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                ensureActive()
                                val length = input.read(buffer)
                                if (length < 0) break
                                out.write(buffer, 0, length)
                            }
                        }
                    }
                    if (!matches(selected, staged, output.receipt, verifyBytes = true)) {
                        throw IOException("Cinemana media copy did not match its proof")
                    }
                    if (selected.find(folder, name) != null) throw IOException("Cinemana output appeared during publication")
                    val renamed = selected.rename(staged, name)
                        ?: throw IOException("The selected provider cannot finalize Cinemana media")
                    val final = selected.find(folder, name)
                    if (final == null || final.uri != renamed || !matches(selected, renamed, output.receipt, verifyBytes = false)) {
                        throw IOException("The selected provider changed the final media name")
                    }
                    renamed
                } catch (error: Exception) {
                    runCatching { selected.delete(staged) }
                    throw error
                }
            }
            val record = Record(
                item = item.copy(
                    sourceUrl = "", sourceHeaders = emptyMap(), sourceResponseHeaders = emptyMap(),
                    sourceSubtitles = emptyList(), subtitleRequests = emptyList(), localFileUri = null,
                    logo = null, poster = null, background = null, episodeThumbnail = null, cinemanaOutput = null,
                    status = DownloadStatus.Completed, downloadedBytes = output.receipt.bytes,
                    totalBytes = output.receipt.bytes, errorMessage = null,
                ),
                relativePath = output.relativePath,
                receipt = output.receipt,
            )
            val entry = selected.createFile(index, "application/json", nameFor(item.id))
            try {
                val encoded = json.encodeToString(record).encodeToByteArray()
                if (encoded.size > INDEX_LIMIT) throw IOException("Cinemana record is too large")
                checkNotNull(selected.resolver.openOutputStream(entry, "wt")).use { it.write(encoded) }
                val saved = read(selected, entry, verifyBytes = false)
                    ?: throw IOException("Library index verification failed")
                if (saved.record != record || saved.uri != finalUri) throw IOException("Library index verification failed")
                paths[finalUri.toString()] = saved
                finalUri.toString()
            } catch (error: Exception) {
                runCatching { selected.delete(entry) }
                throw error
            }
        }
    }

    suspend fun delete(context: Context, value: String, owner: DownloadItem? = null): Boolean = lock.withLock {
        val index = paths[value] ?: return@withLock false
        if (owner != null && !sameDownload(owner, index.record.item)) return@withLock false
        val root = if (index.uri.scheme == "file") {
            val legacy = legacyLocation(context)
            if (legacy != null && index.uri.path.orEmpty().startsWith(checkNotNull(legacy.path) + File.separator)) legacy
            else CinemanaStorage.location
        } else grantedTree(context) ?: return@withLock false
        val documents = CinemanaDocuments(context.contentResolver, root, readLegacy = true)
        runCatching {
            // The record is the portable visibility boundary. Remove the video first so a
            // dead process cannot make a deleted download reappear at the next import.
            val parts = components(index.record.relativePath)
            val media = documents.find(documents.folder(parts.dropLast(1), create = false), parts.last())
            if (media != null && (media.uri != index.uri ||
                    !matches(documents, media.uri, index.record.receipt, verifyBytes = false) ||
                    !documents.delete(media.uri))
            ) return@withLock false
            paths.remove(value)
            runCatching { documents.delete(index.recordUri) }
            runCatching { documents.pruneEmptyMediaFolders(parts.dropLast(1)) }
            true
        }.getOrDefault(false)
    }

    private fun read(
        documents: CinemanaDocuments,
        recordUri: Uri,
        verifyBytes: Boolean,
        profile: Int? = null,
    ): IndexedMedia? = try {
        val record = documents.resolver.openInputStream(recordUri)?.use {
            val bytes = it.readNBytesCompat(INDEX_LIMIT + 1)
            if (bytes.size > INDEX_LIMIT) throw IOException("Cinemana record exceeds the limit")
            json.decodeFromString<Record>(bytes.decodeToString())
        } ?: throw IOException("Unreadable Cinemana record")
        val item = record.item
        if (record.schema != 1 || item.providerAddonId != CINEMANA_STREAM_ADDON_ID ||
            !item.videoId.startsWith("alwan.cinemana:") || !item.parentMetaId.startsWith("alwan.cinemana:") ||
            item.cinemanaProfile == null || (profile != null && item.cinemanaProfile != profile) ||
            item.cinemanaVariantKey.isNullOrBlank() ||
            item.sourceUrl.isNotBlank() || item.sourceHeaders.isNotEmpty() || item.sourceResponseHeaders.isNotEmpty() ||
            item.subtitleRequests.isNotEmpty() || item.sourceSubtitles.isNotEmpty() ||
            item.localFileUri != null || item.status != DownloadStatus.Completed ||
            item.downloadedBytes != record.receipt.bytes || item.totalBytes != record.receipt.bytes
        ) throw IOException("Invalid Cinemana record")
        val parts = components(record.relativePath)
        val folder = documents.folder(parts.dropLast(1), create = false)
        val media = documents.find(folder, parts.last())
        if (media != null && matches(documents, media.uri, record.receipt, verifyBytes)) {
            IndexedMedia(media.uri, recordUri, record)
        } else null
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }

    private fun matches(
        documents: CinemanaDocuments,
        uri: Uri,
        receipt: AndroidRustTransfer.PipelineReceipt,
        verifyBytes: Boolean,
    ): Boolean {
        if (receipt.bytes <= 0 || !receipt.sha256.matches(Regex("[a-f0-9]{64}"))) return false
        val resolver = documents.resolver
        val length = resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
        if (length == null || length >= 0L && length != receipt.bytes) return false
        if (!verifyBytes && length >= 0L) return true
        return resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(128 * 1024)
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > receipt.bytes) return false
                digest.update(buffer, 0, count)
            }
            total == receipt.bytes && digest.digest().hex() == receipt.sha256
        } ?: false
    }

    private fun components(path: String): List<String> = path.split('/').also { parts ->
        require(parts.size in 2..3 && parts.all { CinemanaDocuments.validComponent(it) } &&
            !parts.first().equals("work", true) && parts.last().endsWith(".mkv") && parts.last().length > 4)
    }

    private fun nameFor(id: String): String = MessageDigest.getInstance("SHA-256")
        .digest(id.encodeToByteArray()).hex() + ".json"

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private fun sameDownload(left: DownloadItem, right: DownloadItem): Boolean =
        left.id == right.id && left.videoId == right.videoId && left.parentMetaId == right.parentMetaId &&
            left.cinemanaVariantKey == right.cinemanaVariantKey && left.cinemanaProfile == right.cinemanaProfile

    private fun tree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ROOT, null)?.let(Uri::parse)
            ?: LocalProfileFolder.grantedTree(context)

    private fun granted(context: Context, tree: Uri): Boolean = context.contentResolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    private fun grantedTree(context: Context): Uri? = tree(context)?.takeIf { granted(context, it) }

    fun location(context: Context): Uri? {
        if (CinemanaStorage.allowed(context)) return CinemanaStorage.location
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // A grant from earlier versions is kept for playback and import. It does not bypass
        // the new permission flow unless the user explicitly chose scoped storage again.
        if (CinemanaStorage.supportsDirectAccess(context) && !prefs.getBoolean(FOLDER_SELECTED, false)) return null
        return grantedTree(context)
    }

    private fun legacyLocation(context: Context): Uri? =
        CinemanaStorage.legacyLocation.takeIf { CinemanaStorage.allowed(context) }

    fun storage(context: Context): CinemanaDocuments? =
        location(context)?.let { CinemanaDocuments(context.contentResolver, it) }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val buffer = ByteArray(8192)
        val output = java.io.ByteArrayOutputStream()
        while (output.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
