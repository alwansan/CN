package com.nuvio.app.features.downloads

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object CinemanaDownloadLimits {
    data class Values(
        val video: Int = 2,
        val mkv: Int = 3,
        val automatic: Boolean = true,
        val metadata: Int = 100,
        val videoMiB: Int = 0,
        val downloadShare: Int = 85,
        val fullDownloadSpeed: Boolean = true,
        val orderBatchEpisodes: Boolean = true,
    )

    private val current = MutableStateFlow(Values())
    val values = current.asStateFlow()
    private var prefs: SharedPreferences? = null

    @Synchronized
    fun initialize(context: Context, reload: Boolean = false) {
        if (prefs != null && !reload) return
        val settings = context.getSharedPreferences("cn_download_limits", Context.MODE_PRIVATE)
        prefs = settings
        val saved = Values(
            video = settings.getInt("video", 2).coerceIn(1, 6),
            mkv = settings.getInt("mkv", 3).coerceIn(1, 4),
            automatic = settings.getBoolean("automatic", true),
            metadata = settings.getInt("metadata", 100).coerceIn(1, 100),
            videoMiB = settings.getInt("video_mib", 0).coerceIn(0, 100),
            downloadShare = settings.getInt("download_share", 85).coerceIn(0, 100),
            fullDownloadSpeed = settings.getBoolean("full_download_speed", Values().fullDownloadSpeed),
            orderBatchEpisodes = settings.getBoolean("order_batch_episodes", true),
        )
        apply(saved)
        current.value = saved
    }

    @Synchronized
    fun update(
        video: Int = current.value.video,
        mkv: Int = current.value.mkv,
        automatic: Boolean = current.value.automatic,
        metadata: Int = current.value.metadata,
        videoMiB: Int = current.value.videoMiB,
        downloadShare: Int = current.value.downloadShare,
        fullDownloadSpeed: Boolean = current.value.fullDownloadSpeed,
        orderBatchEpisodes: Boolean = current.value.orderBatchEpisodes,
    ) {
        val value = Values(
            video.coerceIn(1, 6), mkv.coerceIn(1, 4), automatic, metadata.coerceIn(1, 100),
            videoMiB.coerceIn(0, 100), downloadShare.coerceIn(0, 100), fullDownloadSpeed, orderBatchEpisodes,
        )
        if (value == current.value) return
        prefs?.edit()?.putInt("video", value.video)?.putInt("mkv", value.mkv)
            ?.putBoolean("automatic", value.automatic)?.putInt("metadata", value.metadata)
            ?.putInt("video_mib", value.videoMiB)?.putInt("download_share", value.downloadShare)
            ?.putBoolean("full_download_speed", value.fullDownloadSpeed)
            ?.putBoolean("order_batch_episodes", value.orderBatchEpisodes)?.apply()
        apply(value)
        current.value = value
    }

    private fun apply(value: Values) {
        AndroidRustTransfer.setLimits(value.video, value.mkv)
        AndroidRustTransfer.setNetworkPolicy(value.automatic, value.videoMiB, value.downloadShare, value.fullDownloadSpeed)
    }
}
