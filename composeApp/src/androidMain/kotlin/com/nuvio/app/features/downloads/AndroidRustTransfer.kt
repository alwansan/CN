package com.nuvio.app.features.downloads

import android.content.Context
import android.os.SystemClock
import androidx.annotation.Keep
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.streams.StreamSubtitle
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class CinemanaPipelineException(val reason: String, message: String, val recoverable: Boolean = false) : IOException(message)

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

    fun supportsPipeline(context: Context, item: DownloadItem): Boolean =
        item.providerAddonId == CINEMANA_STREAM_ADDON_ID && !item.cinemanaVariantKey.isNullOrBlank() &&
            item.cinemanaProfile != null && available &&
            File(context.applicationInfo.nativeLibraryDir, "libcn_ffmpeg.so").canExecute() &&
            File(context.applicationInfo.nativeLibraryDir, "libcn_ffprobe.so").canExecute()

    fun setLimits(video: Int, mux: Int) {
        if (available) setLimitsNative(video, mux)
    }

    fun setNetworkPolicy(automatic: Boolean, videoMiB: Int, downloadShare: Int, fullDownloadSpeed: Boolean) {
        if (available) networkPolicyNative(automatic, videoMiB * 1024L * 1024L, downloadShare, fullDownloadSpeed)
    }

    private val lastForegroundSample = AtomicLong(-1_000L)
    private val foregroundBytes = AtomicLong()
    private val metadataIo = Dispatchers.IO.limitedParallelism(2)

    fun markForegroundNetwork(bytes: Int = 0) {
        val now = SystemClock.elapsedRealtime()
        val previous = lastForegroundSample.get()
        if (bytes > 0) foregroundBytes.addAndGet(bytes.toLong())
        if (now - previous >= 750 && lastForegroundSample.compareAndSet(previous, now) && available) {
            foregroundNetworkNative(foregroundBytes.getAndSet(0))
        }
    }

    suspend fun metadataWave(ids: List<String>, includeDetails: Boolean, parallel: Int, onEpisode: (String) -> Unit) {
        withOperation(metadataIo) { operation ->
            check(metadataWaveNative(operation, Json.encodeToString(ids), includeDetails, parallel, MetadataEvents(onEpisode)) == 0) {
                "Cinemana metadata wave ended before completion"
            }
        }
    }

    @Keep
    private class MetadataEvents(private val onEpisode: (String) -> Unit) {
        fun episode(payload: String) = onEpisode(payload)
    }

    private external fun networkPolicyNative(automatic: Boolean, videoRate: Long, downloadShare: Int, fullDownloadSpeed: Boolean)
    private external fun foregroundNetworkNative(bytes: Long)
    private external fun metadataWaveNative(
        operation: Long, ids: String, includeDetails: Boolean, parallel: Int, events: MetadataEvents,
    ): Int

    suspend fun runCinemana(
        context: Context,
        item: DownloadItem,
        progress: (Long, Long?) -> Unit,
        onVideoHeaders: () -> Unit,
        onVideoCommitted: () -> Unit,
        prepareOnly: Boolean,
        allowMissingSubtitles: Boolean = false,
        onMuxStarted: () -> Unit = {},
    ): PipelineOutput? = withOperation { operation ->
        val input = pipelineInput(item).copy(prepareOnly = prepareOnly, allowMissingSubtitles = allowMissingSubtitles)
        val shared = CinemanaStorage.allowed(context)
        if (!shared && CinemanaStorage.supportsDirectAccess(context)) {
            throw CinemanaPipelineException("storage_permission", "Allow access to all files to download into Download/cn/work")
        }
        val root = if (shared) CinemanaStorage.root else privateRoot(context)
        val reply = pipelineJson.decodeFromString<PipelineReply>(
            pipelineNative(
                operation,
                root.path,
                shared,
                privateRoot(context).path,
                context.applicationInfo.nativeLibraryDir,
                pipelineJson.encodeToString(input),
                Events({ _, _ -> onVideoHeaders() }, progress, onVideoCommitted, onMuxStarted),
            ) ?: throw IOException("Cinemana download engine returned no result"),
        )
        when (reply.code) {
            0 -> checkNotNull(reply.output) { "Missing Cinemana output" }
            1 -> if (prepareOnly) null else throw IOException("Cinemana did not publish the prepared video")
            -2 -> throw CancellationException("Download cancelled")
            -4 -> throw CinemanaPipelineException("invalid_plan", "Invalid Cinemana media or subtitle plan")
            -5 -> throw CinemanaPipelineException("mkv", "MKV conversion failed; source video retained for retry", reply.recoverable)
            -10 -> throw CinemanaPipelineException("mkv_verification", "MKV verification failed; source video retained for retry", reply.recoverable)
            -6 -> throw CinemanaPipelineException("response", "Cinemana returned an incomplete download response", reply.recoverable)
            -7 -> throw CinemanaPipelineException("network", "Could not connect to or read from the Cinemana media server", reply.recoverable)
            -8 -> throw CinemanaPipelineException("storage", "Could not write Cinemana download data")
            -9 -> throw CinemanaPipelineException("redirect", "The Cinemana media server returned an unsupported redirect")
            -11 -> throw CinemanaPipelineException("journal", "Could not recover the state of this Cinemana download")
            -12 -> throw CinemanaPipelineException("output_conflict", "A different file already occupies this download path")
            -13 -> throw CinemanaPipelineException("empty_output", "Cinemana returned an empty or invalid video or subtitle file")
            -14 -> throw CinemanaPipelineException("source_url", "The Cinemana video or subtitle address is unsupported")
            -15 -> throw CinemanaPipelineException("busy", "This Cinemana download is already active", reply.recoverable)
            -16 -> throw CinemanaPipelineException("empty_output", "The video response cannot be opened as media")
            -17 -> throw CinemanaPipelineException("subtitle_source", "A subtitle link failed; the video is retained")
            -18 -> throw CinemanaPipelineException("resume_unconfirmed", "Cinemana could not confirm the saved range; partial video retained", reply.recoverable)
            -19 -> throw CinemanaPipelineException("non_video_response", "The link returned a page instead of a video")
            in 400..599 -> throw DownloadHttpException(reply.code)
            else -> throw CinemanaPipelineException("unknown", "Cinemana media preparation failed")
        }
    }

    fun discardCinemana(
        context: Context,
        item: DownloadItem,
        sharedOnly: Boolean = false,
        removeUnpublishedOutput: Boolean = false,
    ) {
        if (!supportsPipeline(context, item)) return
        val key = pipelineJson.encodeToString(identity(item))
        if (CinemanaStorage.allowed(context) && CinemanaStorage.root.isDirectory) {
            check(discardPipelineNative(CinemanaStorage.root.path, true, privateRoot(context).path, key, removeUnpublishedOutput) == 0) {
                "Cinemana shared staging cleanup failed"
            }
        }
        val legacy = privateRoot(context)
        if (!sharedOnly && legacy.isDirectory) {
            check(discardPipelineNative(legacy.path, false, legacy.path, key, removeUnpublishedOutput) == 0) {
                "Cinemana legacy staging cleanup failed"
            }
        }
    }

    private fun privateRoot(context: Context): File = File(context.filesDir, "Cinemana")

    private fun identity(item: DownloadItem): Identity {
        val work = item.parentMetaId
        val video = item.videoId
        require(work.startsWith("alwan.cinemana:") && video.startsWith("alwan.cinemana:"))
        return Identity(
            provider = "cinemana",
            work = work,
            video = video,
            variant = "profile:${checkNotNull(item.cinemanaProfile)}:${checkNotNull(item.cinemanaVariantKey)}",
        )
    }

    private fun pipelineInput(item: DownloadItem): PipelineInput {
        val tracks = item.sourceSubtitles.mapNotNull { subtitle ->
            subtitle.providerTrackId?.let { it to subtitle }
        }.distinctBy { it.first }.sortedBy { it.first }.take(128)
        return PipelineInput(
            spec = Spec(
                identity = identity(item),
                title = item.title,
                season = if (item.contentType == "movie") null else item.seasonNumber?.takeIf { it >= 0 }
                    ?: 1.takeIf { item.episodeNumber != null },
                episode = item.episodeNumber?.takeIf { item.contentType != "movie" && it >= 0 },
                subtitles = tracks.map { (id, subtitle) ->
                    Track(
                        provider = "cinemana",
                        track = id,
                        language = subtitle.containerLanguage?.takeIf { it.matches(languageCode) } ?: "und",
                    )
                },
            ),
            video = Source(item.sourceUrl, item.sourceHeaders),
            subtitles = tracks.map { (_, subtitle) ->
                SubtitleInput(
                    Source(subtitle.url, subtitle.headers.orEmpty()),
                    subtitle.format(),
                    subtitle.name,
                )
            },
        )
    }

    private fun StreamSubtitle.format(): String {
        val declared = subtitleFormat?.trim()?.trimStart('.')?.lowercase()
        val suffix = android.net.Uri.parse(url).lastPathSegment?.substringAfterLast('.', "")?.lowercase()
        return (declared?.takeIf { it in formats } ?: suffix?.takeIf { it in formats }) ?: "srt"
    }

    private val formats = setOf("srt", "ass", "ssa", "vtt")
    private val languageCode = Regex("[a-z]{3}")
    private val pipelineJson = Json { encodeDefaults = true }

    @Serializable
    private data class PipelineInput(
        val spec: Spec,
        val video: Source,
        val subtitles: List<SubtitleInput>,
        val prepareOnly: Boolean = false,
        val allowMissingSubtitles: Boolean = false,
    )

    @Serializable
    private data class Spec(
        val identity: Identity,
        val title: String,
        val season: Int?,
        val episode: Int?,
        val subtitles: List<Track>,
        @SerialName("export_mkv") val exportMkv: Boolean = true,
    )

    @Serializable
    internal data class Identity(val provider: String, val work: String, val video: String, val variant: String)

    @Serializable
    private data class Track(val provider: String, val track: String, val language: String)

    @Serializable
    private data class SubtitleInput(val source: Source, val format: String, val label: String?)

    @Serializable
    private data class Source(val url: String, val headers: Map<String, String>)

    @Serializable
    internal data class PipelineReceipt(val bytes: Long, val sha256: String)

    @Serializable
    internal data class PipelineOutput(
        val path: String,
        @SerialName("relative_path") val relativePath: String,
        val receipt: PipelineReceipt,
        @SerialName("omitted_subtitles") val omittedSubtitles: Int = 0,
    )

    @Serializable
    private data class PipelineReply(val code: Int, val output: PipelineOutput? = null, val recoverable: Boolean = false)

    suspend fun download(
        item: DownloadItem,
        directory: File,
        validator: String?,
        onHeaders: (Long?, String?) -> Unit,
        onProgress: (Long, Long?) -> Unit,
    ): File = withOperation { operation ->
        require(item.fileName.isNotBlank() && File(item.fileName).name == item.fileName)
        val partial = File(directory, "${item.fileName}.part")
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

    private suspend fun <T> withOperation(
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        action: (Long) -> T,
    ): T = coroutineScope {
        val operation = createNative()
        check(operation != 0L) { "Could not create native download" }
        val transfer = async(dispatcher) { action(operation) }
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
        private val onVideoCommitted: () -> Unit = {},
        private val onMuxStarted: () -> Unit = {},
    ) {
        fun headers(total: Long, validator: String?) = onHeaders(total.takeIf { it >= 0L }, validator)
        fun progress(bytes: Long, total: Long) = onProgress(bytes, total.takeIf { it >= 0L })
        fun muxStarted() = onMuxStarted()
        fun videoCommitted() = onVideoCommitted()
    }

    fun decodeCpArchive(bytes: ByteArray): String? =
        if (available) decodeCpNative(bytes) else null

    private external fun decodeCpNative(archive: ByteArray): String?
    private external fun setLimitsNative(video: Int, mux: Int)
    private external fun pipelineNative(
        operation: Long, directory: String, shared: Boolean, legacyDirectory: String,
        libraryDirectory: String, plan: String, callbacks: Events,
    ): String?
    private external fun discardPipelineNative(
        directory: String, shared: Boolean, legacyDirectory: String, identity: String, removeUnpublishedOutput: Boolean,
    ): Int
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
