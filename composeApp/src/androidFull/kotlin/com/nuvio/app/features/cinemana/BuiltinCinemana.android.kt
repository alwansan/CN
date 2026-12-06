package com.nuvio.app.features.cinemana

import com.dokar.quickjs.quickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.plugins.runtime.pluginDispatcher
import com.nuvio.app.core.storage.AlwanSearchPreferences
import com.nuvio.app.core.diagnostics.AlwanPerformanceTrace
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.AndroidRustTransfer
import com.nuvio.app.features.downloads.CinemanaDownloadLimits
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import android.util.Base64
import java.io.File
import java.security.MessageDigest

private data class CinemaCall(val expression: String, val result: CompletableDeferred<String>)
private object CinemaRuntime {
    private val scope = CoroutineScope(SupervisorJob() + pluginDispatcher + CoroutineExceptionHandler { _, error -> android.util.Log.e("CinemanaRuntime","Provider runtime initialization failed",error) })
    // Separate QuickJS runtimes may execute independently. The old single actor
    // serialized *all* catalog, search and details HTTP requests across the app.
    // Two workers overlap network waits without a large RAM increase.
    private val requests = Channel<CinemaCall>(Channel.BUFFERED)
    private val subtitleRequests = Channel<CinemaCall>(Channel.BUFFERED)
    private val downloadMapping = Channel<CinemaCall>(Channel.BUFFERED)
    private val cacheLock = Any()
    private val workers = List(2) { scope.launch { runWorker(requests) } }
    private val subtitleWorker = scope.launch { runWorker(subtitleRequests) }
    private val mappingWorker = scope.launch { runWorker(downloadMapping) }
    private val categoryRequests by lazy {
        Channel<CinemaCall>(Channel.BUFFERED).also { queue -> scope.launch { runWorker(queue) } }
    }

    private suspend fun runWorker(queue: Channel<CinemaCall>) {
        quickJs(pluginDispatcher) {
            evaluationTimeoutMillis = 180_000L
            var completion: CompletableDeferred<String>? = null
            var activeCaller: CompletableDeferred<String>? = null
            asyncFunction("__cinema_get") { args ->
                val caller = activeCaller
                if(caller?.isActive != true) throw CancellationException("Superseded Cinemana request")
                val path = args[0].toString()
                require(!path.startsWith('/') && !path.contains("..") && !path.contains('?'))
                val url = "https://cinemana.shabakaty.cc/api/android/$path".toHttpUrl().newBuilder()
                Json.parseToJsonElement(args[1].toString()).jsonObject.forEach { (k,v) ->
                    if (v != JsonNull && v.jsonPrimitive.content.isNotEmpty()) url.addQueryParameter(k,v.jsonPrimitive.content)
                }
                val response = httpRequestRaw("GET",url.build().toString(),mapOf("Accept" to "application/json", "User-Agent" to "Android 15; Cinemana -1; AlwanCinema Addon", "Cache-Control" to "no-cache"),"",false,32*1024*1024)
                if(!caller.isActive) throw CancellationException("Superseded Cinemana request")
                check(response.status in 200..299) { "Cinemana HTTP ${response.status}" }
                require(!response.body.endsWith("...[truncated]")) { "Cinemana response too large" }
                response.body
            }
            asyncFunction("__cinema_recommend") { args ->
                val caller = activeCaller
                if (caller?.isActive != true) throw CancellationException("Superseded Cinemana request")
                val id = (args[0] as? Number)?.toLong() ?: error("Missing recommendation ID")
                require(id in 1L..9_007_199_254_740_991L)
                val response = httpRequestRaw(
                    "POST",
                    "https://recommend.shabakaty.cc/api/recommendation/recommend/",
                    mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
                    buildJsonObject { put("movieId", id) }.toString(),
                    false,
                    2 * 1024 * 1024,
                )
                if (!caller.isActive) throw CancellationException("Superseded Cinemana request")
                check(response.status in 200..299 && !response.body.endsWith("...[truncated]")) {
                    "Cinemana recommendations unavailable (HTTP ${response.status})"
                }
                response.body
            }
            function("__cinema_options") { CinemanaBuiltinSettings.serialized() }
            function("__cinema_hash") { args ->
                // Keep NUL separators escaped until after crossing the QuickJS string bridge.
                val value = Json.parseToJsonElement(args[0].toString()).jsonPrimitive.content
                MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())
                    .joinToString("") { "%02x".format(it) }
            }
            function("__cinema_base64") { args -> Base64.encodeToString(args[0].toString().toByteArray(),Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
            function("__cinema_file") { args ->
                val root = File(AlwanSearchPreferences.applicationContext.cacheDir,"cinemana").apply { mkdirs() }
                fun safe(value: String): File = File(root,value).canonicalFile.also { require(it.path.startsWith(root.canonicalPath+File.separator)) }
                val f = safe(args[1].toString())
                // File operations are serialized across both runtimes, preventing
                // readers from observing a partially-written cached catalog.
                synchronized(cacheLock) {
                    when(args[0].toString()) {
                        "read" -> f.readText()
                        "write" -> {
                            f.parentFile?.mkdirs()
                            val atomic=android.util.AtomicFile(f)
                            val out=atomic.startWrite()
                            try { out.write(args[2].toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
                            catch(t:Throwable) { atomic.failWrite(out); throw t }
                            ""
                        }
                        "rename" -> { val to=safe(args[2].toString()); check(f.renameTo(to)); "" }
                        else -> error("Invalid cache operation")
                    }
                }
            }
            var serial = 0L
            var activeSerial = 0L
            function("__cinema_result") { args ->
                if ((args[0] as? Number)?.toLong() != activeSerial) return@function null
                val error=args[2]?.toString()
                if(error!=null) completion?.completeExceptionally(IllegalStateException(error))
                else completion?.complete(args[1].toString())
                null
            }
            val bundle = withContext(Dispatchers.IO) {
                AlwanSearchPreferences.applicationContext.assets.open("cinemana/bundle.js").bufferedReader().use { it.readText() }
            }
            evaluate<Any?>(bundle)
            for(call in queue) {
                if(!call.result.isActive) continue
                val started=android.os.SystemClock.elapsedRealtime()
                completion=CompletableDeferred()
                activeCaller=call.result
                activeSerial=++serial
                try {
                    evaluate<Any?>("Promise.resolve().then(()=>${call.expression}).then(v=>__cinema_result($activeSerial,v,null),e=>__cinema_result($activeSerial,null,String(e.message||e))); void 0;")
                    val response=withTimeout(180_000) { completion!!.await() }
                    call.result.complete(response)
                } catch(e: Exception) { call.result.completeExceptionally(e) }
                finally {
                    completion=null; activeCaller=null
                    AlwanPerformanceTrace.slow("cinemana_js_request",AlwanPerformanceTrace.elapsed(started),1000L)
                }
            }
        }
    }
    suspend fun fetch(url: String): String {
        AndroidRustTransfer.markForegroundNetwork()
        if (url == "https://cinemana.internal/native/categories.json" ||
            (url.startsWith("https://cinemana.internal/catalog/") && "/cinemana-category-" in url)
        ) {
            return submit(categoryRequests, "cinemaRequest(${JsonPrimitive(url)})")
        }
        // Catalogue discovery and full searches can occupy both general workers.
        val dedicated = url.startsWith("https://cinemana.internal/subtitles/") && subtitleWorker.isActive
        if (!dedicated && workers.none { it.isActive }) error("Cinemana runtimes could not initialize")
        val queue = if (dedicated) subtitleRequests else requests
        return submit(queue, "cinemaRequest(${JsonPrimitive(url)})")
    }

    suspend fun mapDownload(payload: String, type: String, options: String): String {
        check(mappingWorker.isActive) { "Cinemana download mapper unavailable" }
        return submit(downloadMapping, "cinemaDownloadMetadata(${JsonPrimitive(payload)},${JsonPrimitive(type)},${JsonPrimitive(options)})")
    }

    private suspend fun submit(queue: Channel<CinemaCall>, expression: String): String {
        val result = CompletableDeferred<String>()
        return try {
            withTimeout(190_000) {
                queue.send(CinemaCall(expression, result))
                result.await()
            }
        } finally {
            if (result.isActive) result.cancel()
        }
    }
}
internal actual suspend fun fetchBuiltinCinemana(url: String): String = CinemaRuntime.fetch(url)
internal actual val builtinCinemanaAvailable: Boolean = true

internal actual suspend fun resolveCinemanaDownloadWave(
    meta: MetaDetails,
    episodes: List<MetaVideo>,
    includeSubtitles: Boolean,
    onEpisode: suspend (MetaVideo, List<StreamItem>, Int) -> Unit,
) {
    if (episodes.isEmpty()) return
    if (!AndroidRustTransfer.available) {
        for (episode in episodes) {
            val streams = cinemanaDownloadStreams(meta, episode, includeSubtitles)
            onEpisode(episode, streams, if (streams.isEmpty()) 503 else 200)
        }
        return
    }
    val byId = episodes.associateBy { it.id.substringAfter(':') }
    val options = CinemanaBuiltinSettings.serialized()
    val queue = Channel<String>(byId.size)
    coroutineScope {
        launch {
            try {
                AndroidRustTransfer.metadataWave(
                    byId.keys.toList(), includeSubtitles, CinemanaDownloadLimits.values.value.let {
                        if (it.automatic) CINEMANA_METADATA_WAVE else it.metadata
                    },
                ) { queue.trySend(it) }
            } finally {
                queue.close()
            }
        }
        for (payload in queue) {
            val header = Json.parseToJsonElement(payload).jsonObject
            val id = header.getValue("id").jsonPrimitive.content
            val episode = byId[id] ?: continue
            val status = header.getValue("status").jsonPrimitive.int
            val streams = if (status == 200) {
                try {
                    parseCinemanaDownloadStreams(CinemaRuntime.mapDownload(payload, meta.type, options))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    onEpisode(episode, emptyList(), 502)
                    continue
                }
            } else emptyList()
            onEpisode(episode, streams, status)
        }
    }
}
