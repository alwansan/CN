package com.nuvio.app.features.search

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

actual object SearchHistoryStorage {
    private const val payloadKey = "search_history_payload"
    private const val enabledKey = "recent_searches_enabled"
    private const val openedTitlesKey = "cn_opened_search_titles"
    private const val layoutKey = "cn_vertical_search_layout"

    actual fun loadPayload(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(payloadKey))
    }

    actual fun loadEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(enabledKey)
        return if (defaults.objectForKey(key) != null) defaults.boolForKey(key) else null
    }

    actual fun saveEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(enabledKey))
    }

    actual fun loadOpenedTitles(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(openedTitlesKey))

    actual fun saveOpenedTitles(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(openedTitlesKey))
    }

    actual fun loadLayout(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(layoutKey))

    actual fun saveLayout(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(layoutKey))
    }
}
