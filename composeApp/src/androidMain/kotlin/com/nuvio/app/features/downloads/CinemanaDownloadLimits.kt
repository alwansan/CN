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
    data class Values(val video: Int = 2, val mkv: Int = 3)

    private val current = MutableStateFlow(Values())
    val values = current.asStateFlow()
    private var prefs: SharedPreferences? = null

    @Synchronized
    fun initialize(context: Context) {
        if (prefs != null) return
        val settings = context.getSharedPreferences("cn_download_limits", Context.MODE_PRIVATE)
        prefs = settings
        val saved = Values(settings.getInt("video", 2).coerceIn(1, 6), settings.getInt("mkv", 3).coerceIn(1, 4))
        current.value = saved
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            values.collect { value -> AndroidRustTransfer.setLimits(value.video, value.mkv) }
        }
    }

    @Synchronized
    fun update(video: Int = current.value.video, mkv: Int = current.value.mkv) {
        val value = Values(video.coerceIn(1, 6), mkv.coerceIn(1, 4))
        if (value == current.value) return
        prefs?.edit()?.putInt("video", value.video)?.putInt("mkv", value.mkv)?.apply()
        current.value = value
    }
}
