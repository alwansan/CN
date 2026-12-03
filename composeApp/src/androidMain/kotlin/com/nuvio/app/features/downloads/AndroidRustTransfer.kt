package com.nuvio.app.features.downloads

import androidx.annotation.Keep
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Keep
internal object AndroidRustTransfer {
    // This library is only packaged in builds that opt in to the experimental native transport.
    val available by lazy {
        try {
            System.loadLibrary("cn_downloads")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    suspend fun download(
        item: DownloadItem,
        directory: File,
        validator: String?,
        onHeaders: (Long?, String?) -> Unit,
        onProgress: (Long, Long?) -> Unit,
    ): File = coroutineScope {
        require(item.fileName.isNotBlank() && File(item.fileName).name == item.fileName)
        val operation = createNative()
        check(operation != 0L) { "Could not create native download" }
        val partial = File(directory, "${item.fileName}.part")
        val transfer = async(Dispatchers.IO) {
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create downloads directory" }
            val status = executeNative(
                operation,
                item.sourceUrl,
                Json.encodeToString(item.sourceHeaders),
                partial.path,
                validator.orEmpty(),
                Events(onHeaders, onProgress),
            )
            when (status) {
                0 -> partial
                -2 -> throw CancellationException("Download cancelled")
                -3 -> throw IOException("Invalid or incomplete download response")
                -4 -> throw IllegalArgumentException("Invalid download source")
                in 400..599 -> throw DownloadHttpException(status)
                else -> throw IOException("Native download failed")
            }
        }
        try {
            transfer.await()
        } finally {
            cancelNative(operation)
            withContext(NonCancellable) { transfer.join() }
            releaseNative(operation)
        }
    }

    @Keep
    private class Events(
        private val onHeaders: (Long?, String?) -> Unit,
        private val onProgress: (Long, Long?) -> Unit,
    ) {
        fun headers(total: Long, validator: String?) = onHeaders(total.takeIf { it >= 0L }, validator)
        fun progress(bytes: Long, total: Long) = onProgress(bytes, total.takeIf { it >= 0L })
    }

    private external fun createNative(): Long
    private external fun cancelNative(operation: Long)
    private external fun releaseNative(operation: Long)
    private external fun executeNative(
        operation: Long,
        url: String,
        headers: String,
        partial: String,
        validator: String,
        callbacks: Events,
    ): Int
}
