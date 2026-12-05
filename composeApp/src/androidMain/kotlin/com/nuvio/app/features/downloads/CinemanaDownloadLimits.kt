package com.nuvio.app.features.downloads

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asStateFlow

internal object CinemanaDownloadLimits {
    data class Values(
        val video: Int = 2,
        val mkv: Int = 3,
        val automatic: Boolean = true,
        val metadata: Int = 100,
        val videoMiB: Int = 0,
    )

    private val current = MutableStateFlow(Values())
    val values = current.asStateFlow()
    private var prefs: SharedPreferences? = null

    @Synchronized
    fun initialize(context: Context) {
        if (prefs != null) return
        val settings = context.getSharedPreferences("cn_download_limits", Context.MODE_PRIVATE)
        prefs = settings
        val saved = Values(
            video = settings.getInt("video", 2).coerceIn(1, 6),
            mkv = settings.getInt("mkv", 3).coerceIn(1, 4),
            automatic = settings.getBoolean("automatic", true),
            metadata = settings.getInt("metadata", 100).coerceIn(1, 100),
            videoMiB = settings.getInt("video_mib", 0).coerceIn(0, 100),
        )
        current.value = saved
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            values.collect { value ->
                AndroidRustTransfer.setLimits(value.video, value.mkv)
                AndroidRustTransfer.setNetworkPolicy(value.automatic, value.videoMiB)
            }
        }
    }

    @Synchronized
    fun update(
        video: Int = current.value.video,
        mkv: Int = current.value.mkv,
        automatic: Boolean = current.value.automatic,
        metadata: Int = current.value.metadata,
        videoMiB: Int = current.value.videoMiB,
    ) {
        val value = Values(video.coerceIn(1, 6), mkv.coerceIn(1, 4), automatic, metadata.coerceIn(1, 100), videoMiB.coerceIn(0, 100))
        if (value == current.value) return
        prefs?.edit()?.putInt("video", value.video)?.putInt("mkv", value.mkv)
            ?.putBoolean("automatic", value.automatic)?.putInt("metadata", value.metadata)
            ?.putInt("video_mib", value.videoMiB)?.apply()
        current.value = value
    }
}
