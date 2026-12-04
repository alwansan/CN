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
    private const val FOLLOW_DOWNLOADS = "follow_downloads"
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
            changes.trySend(Unit)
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
        if (restore) {
            val documents = CinemanaDocuments(resolver, tree)
            val data = documents.folder(listOf("work", "data"), create = false)
            val account = documents.find(data, "local-account")?.takeIf { it.mime == Document.MIME_TYPE_DIR }
            // CN kept account backups beside the library index before adopting CP's account directory.
            val candidates = account?.let { backups(resolver, tree, it.uri) }.orEmpty() +
                backups(resolver, tree, data)
            val recovered = candidates.any { backup ->
                try {
                    LocalProfileFiles.stageImport(context, backup.uri)
                    true
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    false
                }
            }
            val migratedCp = !recovered && account != null &&
                listOf("account.bin", "account.bin.bak").any { name ->
                    val file = documents.find(account.uri, name) ?: return@any false
                    try {
                        checkNotNull(resolver.openInputStream(file.uri)).use {
                            LocalProfileFiles.stageCpAccount(context, CpLocalAccount.read(it))
                        }
                        true
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        false
                    }
                }
            if (!recovered && !migratedCp) throw IOException("No valid local profile backup in this folder")
            waitingForRestart = true
        } else {
            saveVerified(context, tree, backupFolder(resolver, tree, create = true))
        }
        check(settings(context).edit().putString(ROOT, tree.toString()).putBoolean(FOLLOW_DOWNLOADS, false).commit()) {
            "Unable to save folder permission"
        }
        initialize(context)
    }

    /** A folder grant can also keep local account data, unless the user chose a separate backup folder. */
    suspend fun enableForDownloads(context: Context, tree: Uri) = lock.withLock {
        val settings = settings(context)
        if (waitingForRestart || (grantedTree(context) != null && !settings.getBoolean(FOLLOW_DOWNLOADS, false))) return@withLock
        if (grantedTree(context) == tree) return@withLock
        check(settings.edit().putString(ROOT, tree.toString()).putBoolean(FOLLOW_DOWNLOADS, true).commit())
        initialize(context)
        changes.trySend(Unit)
        Unit
    }

    private fun settings(context: Context): SharedPreferences =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun grantedTree(context: Context): Uri? =
        settings(context).getString(ROOT, null)?.let(Uri::parse)

    private fun backupFolder(resolver: ContentResolver, tree: Uri, create: Boolean): Uri =
        CinemanaDocuments(resolver, tree).folder(listOf("work", "data", "local-account"), create)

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

    private fun backups(resolver: ContentResolver, tree: Uri, parent: Uri): List<CinemanaDocuments.Child> =
        CinemanaDocuments(resolver, tree).children(parent)
            .filter { it.mime != Document.MIME_TYPE_DIR && backupName.matches(it.name) }
            .sortedByDescending(CinemanaDocuments.Child::name)

}
