package com.nuvio.app.core.diagnostics

import android.os.SystemClock
import com.nuvio.app.core.storage.AlwanSearchPreferences
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Minimal, asynchronous, privacy-preserving diagnostics for slow operations. */
internal object AlwanPerformanceTrace {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    fun elapsed(start: Long): Long = SystemClock.elapsedRealtime() - start
    fun slow(operation: String, elapsedMs: Long, thresholdMs: Long = 500L) {
        if (elapsedMs < thresholdMs) return
        // Caller paths/search queries, cookies, account identifiers and tokens are never logged.
        val safeName = operation.filter { it.isLetterOrDigit() || it in "_-." }.take(48)
        scope.launch {
            runCatching {
                val directory = AlwanSearchPreferences.applicationContext.filesDir
                    .resolve("cn-diagnostics").apply { mkdirs() }
                val file = File(directory, "performance.log")
                if (file.length() > 1024 * 1024) {
                    val rotated = File(directory, "performance.previous.log")
                    if (rotated.exists()) rotated.delete()
                    file.renameTo(rotated)
                }
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file.appendText("$stamp $safeName ${elapsedMs}ms\n")
            }.onFailure { android.util.Log.w("AlwanPerf", "Could not write performance trace") }
        }
    }
}
