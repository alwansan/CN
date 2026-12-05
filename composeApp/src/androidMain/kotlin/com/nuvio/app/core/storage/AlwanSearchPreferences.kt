package com.nuvio.app.core.storage

import android.content.Context
import com.nuvio.app.features.cinemana.CinemanaBuiltinSettings
import com.nuvio.app.features.search.AlwanSearchSettings

internal object AlwanSearchPreferences {
    lateinit var applicationContext: Context
        private set

    fun restore(context: Context) {
        applicationContext = context.applicationContext
        val prefs = applicationContext.getSharedPreferences("alwan_layout", Context.MODE_PRIVATE)
        CinemanaBuiltinSettings.restore(prefs.getString("cinemana_options", null))
        CinemanaBuiltinSettings.persist = { prefs.edit().putString("cinemana_options", it).apply() }
        AlwanSearchSettings.enabled.value = prefs.getBoolean("vertical_search", true)
        AlwanSearchSettings.persist = { prefs.edit().putBoolean("vertical_search", it).apply() }
    }
}
