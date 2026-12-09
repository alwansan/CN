package com.nuvio.app.features.downloads

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object DownloadsStorage {
    private const val preferencesName = "nuvio_downloads"
    private const val payloadKey = "downloads_payload"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(profile: Int): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey, profile), null)

    actual fun savePayload(payload: String, profile: Int) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey, profile), payload)
            ?.apply()
    }

    actual fun loadPresentation(profile: Int): String? =
        preferences?.getString(ProfileScopedKey.of("cn_download_presentation", profile), null)

    actual fun savePresentation(profile: Int, payload: String) {
        preferences?.edit()?.putString(ProfileScopedKey.of("cn_download_presentation", profile), payload)?.apply()
    }

    actual fun loadFailures(profile: Int): String? =
        preferences?.getString(ProfileScopedKey.of("cn_download_failures", profile), null)

    actual fun saveFailures(profile: Int, payload: String) {
        preferences?.edit()?.putString(ProfileScopedKey.of("cn_download_failures", profile), payload)?.apply()
    }
}
