package com.nuvio.app.features.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.core.storage.ProfileScopedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

@Composable
internal actual fun rememberCinemanaSubtitleFiles(
    onImported: (AddonSubtitle?) -> Unit,
    onFolderChosen: (String, String) -> Unit,
): CinemanaSubtitleFiles? {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val imported = rememberUpdatedState(onImported)
    val folderChosen = rememberUpdatedState(onFolderChosen)
    val storage = remember(context) { AndroidSubtitleFiles(context) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { imported.value(storage.importFile(uri)) }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            storage.grantFolder(uri)?.let { name -> folderChosen.value(uri.toString(), name) }
        }
    }
    return remember(file, folder, storage) {
        object : CinemanaSubtitleFiles by storage {
            override fun chooseFile() = file.launch(arrayOf("*/*"))
            override fun chooseFolder() = folder.launch(null)
        }
    }
}

private class AndroidSubtitleFiles(private val context: Context) : CinemanaSubtitleFiles {
    private val resolver get() = context.contentResolver
    private val prefs = context.getSharedPreferences("cn_subtitle_folders", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val indexLock = Mutex()
    private var indexKey: Pair<String, Int>? = null
    private var indexedFiles: List<SubtitleFolderEntry> = emptyList()

    override fun chooseFile() = Unit
    override fun chooseFolder() = Unit

    override fun load(workId: String): FollowedSubtitleFolder =
        prefs.getString(ProfileScopedKey.of(workId), null)?.let {
            runCatching { json.decodeFromString<FollowedSubtitleFolder>(it) }.getOrNull()
        } ?: FollowedSubtitleFolder()

    override fun save(workId: String, settings: FollowedSubtitleFolder) {
        val key = ProfileScopedKey.of(workId)
        val edit = prefs.edit()
        if (settings == FollowedSubtitleFolder()) edit.remove(key) else edit.putString(key, json.encodeToString(settings))
        edit.apply()
    }

    @Serializable
    private data class ImportedFile(val id: String, val pathname: String, val name: String)

    override fun loadImported(workId: String, videoId: String): AddonSubtitle? {
        val raw = prefs.getString(importKey(workId, videoId), null) ?: return null
        val imported = runCatching { json.decodeFromString<ImportedFile>(raw) }.getOrNull() ?: return null
        val local = File(context.filesDir, "cn-player-subtitles/${imported.pathname}")
        if (!local.isFile) return null
        return AddonSubtitle(imported.id, Uri.fromFile(local).toString(), "und", imported.name)
    }

    override fun saveImported(workId: String, videoId: String, subtitle: AddonSubtitle) {
        val path = Uri.parse(subtitle.url).lastPathSegment ?: return
        val file = ImportedFile(subtitle.id, path, subtitle.display)
        prefs.edit().putString(importKey(workId, videoId), json.encodeToString(file)).apply()
    }

    private fun importKey(workId: String, videoId: String) = ProfileScopedKey.of("import:${workId.length}:$workId$videoId")

    suspend fun grantFolder(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val root = DocumentsContract.getTreeDocumentId(uri)
            name(DocumentsContract.buildDocumentUriUsingTree(uri, root)) ?: root.substringAfterLast('/')
        }.getOrNull()
    }

    suspend fun importFile(uri: Uri): AddonSubtitle? = withContext(Dispatchers.IO) {
        val filename = name(uri) ?: return@withContext null
        copySubtitle(uri, filename, CN_IMPORTED_SUBTITLE)
    }

    override suspend fun find(settings: FollowedSubtitleFolder, season: Int?, episode: Int, revision: Int): AddonSubtitle? =
        withContext(Dispatchers.IO) {
            val tree = settings.tree?.let(Uri::parse) ?: return@withContext null
            try {
                val files = indexLock.withLock {
                    val key = tree.toString() to revision
                    if (key != indexKey) {
                        indexedFiles = scanFolder(tree)
                        indexKey = key
                    }
                    indexedFiles
                }
                matchingSubtitleFiles(files, season, episode).firstNotNullOfOrNull { file ->
                    ensureActive()
                    copySubtitle(DocumentsContract.buildDocumentUriUsingTree(tree, file.documentId), file.filename, CN_FOLLOWED_SUBTITLE)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    private suspend fun scanFolder(tree: Uri): List<SubtitleFolderEntry> {
        val folders = ArrayDeque<Pair<String, List<String>>>()
        val visited = mutableSetOf<String>()
        val files = mutableListOf<SubtitleFolderEntry>()
        val root = DocumentsContract.getTreeDocumentId(tree)
        folders.add(root to emptyList())
        val coroutine = kotlinx.coroutines.currentCoroutineContext()
        while (folders.isNotEmpty()) {
            coroutine.ensureActive()
            val (id, path) = folders.removeFirst()
            if (!visited.add(id)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            resolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    coroutine.ensureActive()
                    val child = cursor.getString(0) ?: continue
                    val filename = cursor.getString(1) ?: continue
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        folders.add(child to (path + filename))
                    } else if (filename.substringAfterLast('.', "").lowercase() in supportedSubtitleFileExtensions) {
                        files.add(SubtitleFolderEntry(child, filename, path))
                    }
                }
            }
        }
        return files
    }

    override suspend fun readLocalSubtitle(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openInputStream(Uri.parse(url))?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
    }

    private fun name(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    private fun copySubtitle(uri: Uri, filename: String, prefix: String): AddonSubtitle? {
        val extension = filename.substringAfterLast('.', "").lowercase()
        if (extension !in supportedSubtitleFileExtensions) return null
        return runCatching {
            val root = if (prefix == CN_IMPORTED_SUBTITLE) context.filesDir else context.cacheDir
            val directory = File(root, "cn-player-subtitles").apply { mkdirs() }
            val temporary = File.createTempFile("copy-", ".$extension", directory)
            try {
                val input = resolver.openInputStream(uri) ?: return null
                val hash = MessageDigest.getInstance("SHA-256")
                java.security.DigestInputStream(input, hash).use { source ->
                    temporary.outputStream().use { source.copyTo(it) }
                }
                if (temporary.length() == 0L) return null
                val identity = hash.digest().joinToString("") { "%02x".format(it) }
                val destination = File(directory, "$identity.$extension")
                if (!destination.isFile && !temporary.renameTo(destination)) return null
                AddonSubtitle(
                    id = "$prefix$identity",
                    url = Uri.fromFile(destination).toString(),
                    language = "und",
                    display = filename,
                )
            } finally {
                temporary.delete()
            }
        }.getOrNull()
    }
}
