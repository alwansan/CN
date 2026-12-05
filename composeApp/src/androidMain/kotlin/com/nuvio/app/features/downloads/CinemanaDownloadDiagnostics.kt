package com.nuvio.app.features.downloads

import android.content.Context
import android.util.AtomicFile
import android.webkit.MimeTypeMap
import com.nuvio.app.core.storage.CinemanaStorage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keep actionable diagnostics even when the transfer fails before producing a file. */
internal object CinemanaDownloadDiagnostics {
    private const val limit = 64 * 1024
    private val lock = Mutex()

    suspend fun record(context: Context, event: String) = withContext(Dispatchers.IO) {
        require(event.length in 1..64 && event.all { it in 'a'..'z' || it in '0'..'9' || it == '_' })
        lock.withLock {
            runCatching {
                val log = File(context.filesDir, "Cinemana/work/log")
                check(log.isDirectory || log.mkdirs())
                val file = File(log, "download-events.log")
                if (file.length() >= limit) {
                    val previous = AtomicFile(File(log, "download-events.previous.log"))
                    val output = previous.startWrite()
                    try {
                        file.inputStream().use { it.copyTo(output) }
                        previous.finishWrite(output)
                    } catch (error: Exception) {
                        previous.failWrite(output)
                        throw error
                    }
                    check(file.delete())
                }
                file.appendText("${System.currentTimeMillis()} $event\n")
                val documents = CinemanaMediaLibrary.storage(context) ?: return@runCatching
                val folder = documents.logFolder()
                val sources = if (CinemanaStorage.allowed(context)) listOf(file)
                    else listOf(file, File(log, "cn-downloads.log"), File(log, "cn-downloads.previous.log"))
                for (source in sources) {
                    if (!source.isFile || source.length() !in 1L..(limit * 2L)) continue
                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(source.extension)
                        ?: "application/octet-stream"
                    val target = documents.find(folder, source.name)?.uri
                        ?: documents.createFile(folder, mime, source.name)
                    checkNotNull(documents.resolver.openOutputStream(target, "wt")).use { output ->
                        source.inputStream().use { it.copyTo(output) }
                    }
                }
            }.onFailure { android.util.Log.w("CNDownloads", "Download diagnostics are not writable") }
        }
    }
}
