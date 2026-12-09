package com.nuvio.app.features.downloads

import com.nuvio.app.features.profiles.ProfileRepository

internal expect object DownloadsStorage {
    fun loadPayload(profile: Int = ProfileRepository.activeProfileId): String?
    fun savePayload(payload: String, profile: Int = ProfileRepository.activeProfileId)
    fun loadPresentation(profile: Int): String?
    fun savePresentation(profile: Int, payload: String)
    fun loadFailures(profile: Int): String?
    fun saveFailures(profile: Int, payload: String)
}
