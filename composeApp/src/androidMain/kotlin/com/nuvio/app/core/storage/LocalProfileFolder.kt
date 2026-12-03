package com.nuvio.app.core.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.isAnonymous
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Writes account snapshots only to a folder explicitly selected through Android's SAF. */
internal object LocalProfileFolder {
    private const val STORE = "cn_local_profile_folder"
    private const val ROOT = "tree_uri"
    private val backupName = Regex("""cn-profile-(\d{13})-[a-f0-9]{8}\.zip""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        changes.trySend(Unit)
    }
    private var started = false
    private var waitingForRestart = false

    @Synchronized
    fun initialize(context: Context) {
        val app = context.applicationContext
        if (started || settings(app).getString(ROOT, null) == null) return
        started = true
        scope.launch {
            LocalProfileFiles.preferenceNames.forEach { name ->
                app.getSharedPreferences(name, Context.MODE_PRIVATE)
                    .registerOnSharedPreferenceChangeListener(onChange)
            }
            for (change in changes) {
                delay(8_000L)
                changes.tryReceive()
                lock.withLock {
                    if (waitingForRestart || !AuthRepository.state.value.isAnonymous) return@withLock
                    val tree = settings(app).getString(ROOT, null)?.let(Uri::parse) ?: return@withLock
                    try {
                        val folder = backupFolder(app.contentResolver, tree, create = true)
                        saveVerified(app, tree, folder)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.w("CNProfileFolder", "Automatic profile backup is unavailable")
                    }
                }
            }
        }
    }

    /** Called from the settings I/O dispatcher after a successful OpenDocumentTree result. */
    suspend fun attach(context: Context, tree: Uri, restore: Boolean): Unit = lock.withLock {
        check(!waitingForRestart) { "Restart before changing the profile backup" }
        check(AuthRepository.state.value.isAnonymous) { "The profile is not local" }
        require(DocumentsContract.isTreeUri(tree))
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        val folder = backupFolder(resolver, tree, create = !restore)
        if (restore) {
            val recovered = backups(resolver, tree, folder).any { backup ->
                try {
                    LocalProfileFiles.stageImport(context, backup.uri)
                    true
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    false
                }
            }
            if (!recovered) throw IOException("No valid local profile backup in this folder")
            waitingForRestart = true
        } else {
            saveVerified(context, tree, folder)
        }
        check(settings(context).edit().putString(ROOT, tree.toString()).commit()) {
            "Unable to save folder permission"
        }
        initialize(context)
    }

    private fun settings(context: Context): SharedPreferences =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private fun backupFolder(resolver: ContentResolver, tree: Uri, create: Boolean): Uri {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val name = resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        val cinemana = if (name == "Cinemana") root else directory(resolver, tree, root, "Cinemana", create)
        val work = directory(resolver, tree, cinemana, "work", create)
        return directory(resolver, tree, work, "data", create)
    }

    private fun directory(resolver: ContentResolver, tree: Uri, parent: Uri, name: String, create: Boolean): Uri {
        val match = children(resolver, tree, parent).firstOrNull { it.name == name }
        if (match != null) {
            if (match.mime != Document.MIME_TYPE_DIR) throw IOException("Folder name already used by a file")
            return match.uri
        }
        if (!create) throw IOException("Backup folder does not exist")
        return DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Could not create profile backup folder")
    }

    private fun saveVerified(context: Context, tree: Uri, folder: Uri) {
        val resolver = context.contentResolver
        val name = "cn-profile-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.zip"
        val target = DocumentsContract.createDocument(resolver, folder, "application/zip", name)
            ?: throw IOException("Could not create profile backup")
        try {
            val displayName = resolver.query(target, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (displayName == null || !backupName.matches(displayName)) {
                throw IOException("The document provider changed the backup filename")
            }
            LocalProfileFiles.export(context, target)
            LocalProfileFiles.verify(context, target)
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw error
        }
        // Preserve a previous readable copy. A dead process can leave an incomplete new document.
        var keptPrevious = false
        for (previous in backups(resolver, tree, folder)) {
            if (previous.name == name || previous.uri == target) continue
            if (!keptPrevious && runCatching { LocalProfileFiles.verify(context, previous.uri) }.isSuccess) {
                keptPrevious = true
            } else if (keptPrevious) {
                runCatching { DocumentsContract.deleteDocument(resolver, previous.uri) }
            }
        }
    }

    private fun backups(resolver: ContentResolver, tree: Uri, parent: Uri): List<FolderChild> =
        children(resolver, tree, parent)
            .filter { it.mime != Document.MIME_TYPE_DIR && backupName.matches(it.name) }
            .sortedByDescending(FolderChild::name)

    private fun children(resolver: ContentResolver, tree: Uri, directory: Uri): List<FolderChild> {
        val contents = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(directory))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        return resolver.query(contents, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    add(FolderChild(uri, cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty()))
                }
            }
        } ?: throw IOException("Unable to read backup folder")
    }

    private data class FolderChild(val uri: Uri, val name: String, val mime: String)
}
