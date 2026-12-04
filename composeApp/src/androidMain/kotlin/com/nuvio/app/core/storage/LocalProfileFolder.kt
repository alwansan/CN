package com.nuvio.app.core.storage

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

/** Keeps local account snapshots in the writable Cinemana storage location. */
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
                    val location = settings(app).getString(ROOT, null)?.let(Uri::parse) ?: return@withLock
                    try {
                        if (location == CinemanaStorage.location && !CinemanaStorage.allowed(app)) return@withLock
                        val documents = CinemanaDocuments(app.contentResolver, location)
                        saveVerified(app, documents)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.w("CNProfileFolder", "Automatic profile backup is unavailable")
                    }
                }
            }
        }
    }

    /** Called from the settings I/O dispatcher. */
    suspend fun attach(context: Context, location: Uri, restore: Boolean): Unit = lock.withLock {
        check(!waitingForRestart) { "Restart before changing the profile backup" }
        check(AuthRepository.state.value.isAnonymous) { "The profile is not local" }
        val resolver = context.contentResolver
        if (location == CinemanaStorage.location) {
            check(CinemanaStorage.allowed(context))
        } else {
            require(DocumentsContract.isTreeUri(location))
            resolver.takePersistableUriPermission(
                location, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val documents = CinemanaDocuments(resolver, location)
        if (restore) {
            val data = documents.folder(listOf("work", "data"), create = false)
            val account = documents.find(data, "local-account")?.takeIf { it.mime == Document.MIME_TYPE_DIR }
            // CN kept account backups beside the library index before adopting CP's account directory.
            val candidates = account?.let { backups(documents, it.uri) }.orEmpty() + backups(documents, data)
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
            saveVerified(context, documents)
        }
        check(settings(context).edit().putString(ROOT, location.toString()).putBoolean(FOLLOW_DOWNLOADS, false).commit()) {
            "Unable to save folder permission"
        }
        initialize(context)
    }

    /** Downloads also keep account data unless the user chose a separate backup folder. */
    suspend fun enableForDownloads(context: Context, location: Uri) = lock.withLock {
        val settings = settings(context)
        if (waitingForRestart || (grantedTree(context) != null && !settings.getBoolean(FOLLOW_DOWNLOADS, false))) return@withLock
        if (settings.getString(ROOT, null) == location.toString()) return@withLock
        check(settings.edit().putString(ROOT, location.toString()).putBoolean(FOLLOW_DOWNLOADS, true).commit())
        initialize(context)
        changes.trySend(Unit)
        Unit
    }

    private fun settings(context: Context): SharedPreferences =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun grantedTree(context: Context): Uri? =
        settings(context).getString(ROOT, null)?.let(Uri::parse)?.takeIf(DocumentsContract::isTreeUri)

    private fun saveVerified(context: Context, documents: CinemanaDocuments) {
        val folder = documents.folder(listOf("work", "data", "local-account"), create = true)
        val name = "cn-profile-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.zip"
        val target = documents.createFile(folder, "application/zip", name)
        try {
            LocalProfileFiles.export(context, target)
            LocalProfileFiles.verify(context, target)
        } catch (error: Exception) {
            runCatching { documents.delete(target) }
            throw error
        }
        // Preserve a previous readable copy. A dead process can leave an incomplete new document.
        var keptPrevious = false
        for (previous in backups(documents, folder)) {
            if (previous.name == name || previous.uri == target) continue
            if (!keptPrevious && runCatching { LocalProfileFiles.verify(context, previous.uri) }.isSuccess) {
                keptPrevious = true
            } else if (keptPrevious) {
                runCatching { documents.delete(previous.uri) }
            }
        }
    }

    private fun backups(documents: CinemanaDocuments, parent: Uri): List<CinemanaDocuments.Child> =
        documents.children(parent)
            .filter { it.mime != Document.MIME_TYPE_DIR && backupName.matches(it.name) }
            .sortedByDescending(CinemanaDocuments.Child::name)

}
