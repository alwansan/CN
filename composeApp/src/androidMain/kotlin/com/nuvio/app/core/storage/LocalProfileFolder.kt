package com.nuvio.app.core.storage

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One writer for the CP-style local account, with a last readable copy after replacement. */
internal object LocalProfileFolder {
    private const val STORE = "cn_local_profile_folder"
    private const val ROOT = "cn_tree_uri"
    private const val ACCOUNT = "account.bin"
    private const val PREVIOUS = "account.bin.bak"
    private const val PENDING = "account.bin.pending"
    private val dataPath = listOf("work", "data")
    private val accountPath = dataPath + "local-account"
    private val legacyName = Regex("""cn-profile-(\d{13})-[a-f0-9]{8}\.zip""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> requestSync() }
    private var started = false
    @Volatile private var waitingForRestart = false
    @Volatile private var appliedImport = false

    @Synchronized
    fun initialize(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            LocalProfileFiles.preferenceNames.forEach { name ->
                app.getSharedPreferences(name, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(onChange)
            }
            requestSync()
            for (change in changes) {
                delay(2_000)
                changes.tryReceive()
                lock.withLock {
                    if (waitingForRestart || LocalProfileFiles.needsStartupImport(app)) return@withLock
                    val location = activeLocation(app) ?: return@withLock
                    try {
                        sync(app, CinemanaDocuments(app.contentResolver, location), replaceAccount = appliedImport)
                        appliedImport = false
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.w("CNProfileFolder", "Local account synchronization did not complete")
                    }
                }
            }
        }
    }

    fun requestSync() {
        changes.trySend(Unit)
    }

    fun accountApplied() {
        appliedImport = true
        waitingForRestart = false
        requestSync()
    }

    suspend fun importFile(context: Context, uri: Uri) = lock.withLock {
        LocalProfileFiles.stageImport(context, uri)
        waitingForRestart = true
    }

    fun shouldRestoreAtStartup(context: Context): Boolean =
        CinemanaStorage.allowed(context) && LocalProfileFiles.canAutomaticallyRestore(context)

    /** Runs before the repositories open their local state on a fresh install. */
    fun stageAtStartup(context: Context): Boolean =
        stageFrom(context, CinemanaDocuments(context.contentResolver, CinemanaStorage.location))

    suspend fun attach(context: Context, location: Uri, restore: Boolean): Unit = lock.withLock {
        check(!waitingForRestart) { "Restart before changing the local account" }
        val resolver = context.contentResolver
        if (location == CinemanaStorage.location) {
            check(CinemanaStorage.allowed(context))
        } else {
            require(DocumentsContract.isTreeUri(location))
            resolver.takePersistableUriPermission(
                location, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val documents = CinemanaDocuments(resolver, location, readLegacy = restore)
        if (restore) {
            check(stageFrom(context, documents)) { "No readable local account was found" }
            waitingForRestart = true
        } else {
            sync(context, documents, replaceAccount = true)
        }
        // Restoring from another directory must not redirect synchronization away from Download/cn.
    }

    /** Initialize after the user explicitly grants access; do not overwrite a different account. */
    suspend fun enableForDownloads(context: Context, location: Uri): Boolean = lock.withLock {
        if (location != CinemanaStorage.location) {
            check(settings(context).edit().putString(ROOT, location.toString()).commit())
        }
        val documents = CinemanaDocuments(context.contentResolver, location)
        if (!waitingForRestart && LocalProfileFiles.canAutomaticallyRestore(context)) {
            waitingForRestart = stageFrom(context, documents)
        }
        initialize(context)
        requestSync()
        waitingForRestart
    }

    private fun activeLocation(context: Context): Uri? =
        if (CinemanaStorage.allowed(context)) CinemanaStorage.location
        else settings(context).getString(ROOT, null)?.let(Uri::parse)?.takeIf { uri ->
            context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
        }

    private fun settings(context: Context): SharedPreferences = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun grantedTree(context: Context): Uri? =
        (settings(context).getString(ROOT, null) ?: settings(context).getString("tree_uri", null))
            ?.let(Uri::parse)?.takeIf(DocumentsContract::isTreeUri)

    private fun stageFrom(context: Context, documents: CinemanaDocuments): Boolean {
        val data = try {
            documents.folder(dataPath, create = false)
        } catch (_: IOException) {
            return false
        }
        val folder = documents.find(data, "local-account")
            ?.takeIf { it.mime == DocumentsContract.Document.MIME_TYPE_DIR }?.uri
        if (folder != null) {
            for (name in listOf(ACCOUNT, PREVIOUS)) {
                val stored = documents.find(folder, name) ?: continue
                val account = read(documents, stored.uri) ?: continue
                LocalProfileFiles.stageCpAccount(context, account.second)
                return true
            }
        }
        val legacy = (folder?.let(documents::children).orEmpty() + documents.children(data))
            .filter { legacyName.matches(it.name) }.sortedByDescending { it.name }
        return legacy.any { file -> runCatching { LocalProfileFiles.stageImport(context, file.uri) }.isSuccess }
    }

    private fun sync(context: Context, documents: CinemanaDocuments, replaceAccount: Boolean) {
        val folder = documents.folder(accountPath, create = true)
        val current = documents.find(folder, ACCOUNT)
        val previous = documents.find(folder, PREVIOUS)
        val validCurrent = current?.let { read(documents, it.uri) }
        val existing = validCurrent ?: previous?.let { read(documents, it.uri) }
        if ((current != null || previous != null) && existing == null) {
            throw IOException("Existing account cannot be read")
        }
        if (!replaceAccount && existing != null && !LocalProfileFiles.ownsAccount(context, existing.second)) return
        val bytes = LocalProfileFiles.snapshot(context, existing?.second).encode()
        if (validCurrent?.first?.contentEquals(bytes) == true) return
        documents.find(folder, PENDING)?.let { check(documents.delete(it.uri)) }
        val staged = documents.createFile(folder, "application/octet-stream", PENDING)
        try {
            checkNotNull(documents.resolver.openOutputStream(staged, "wt")).use { stream ->
                stream.write(bytes)
                stream.flush()
                if (staged.scheme == "file" && stream is FileOutputStream) stream.fd.sync()
            }
            require(read(documents, staged)?.first?.contentEquals(bytes) == true)
            if (validCurrent != null) {
                if (previous != null) check(documents.delete(previous.uri))
                checkNotNull(documents.rename(checkNotNull(current).uri, PREVIOUS))
            } else if (current != null) {
                check(documents.delete(current.uri))
            }
            checkNotNull(documents.rename(staged, ACCOUNT))
        } finally {
            if (documents.find(folder, PENDING)?.uri == staged) runCatching { documents.delete(staged) }
        }
    }

    private fun read(documents: CinemanaDocuments, uri: Uri): Pair<ByteArray, CpLocalAccount>? = runCatching {
        val bytes = checkNotNull(documents.resolver.openInputStream(uri)).use { it.readBounded(CpLocalAccount.MAX_ARCHIVE_BYTES) }
        val account = CpLocalAccount.read(bytes)
        LocalProfileFiles.preferenceEntries(account)
        bytes to account
    }.getOrNull()
}
