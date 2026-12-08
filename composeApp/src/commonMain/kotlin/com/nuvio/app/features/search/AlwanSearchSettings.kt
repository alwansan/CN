package com.nuvio.app.features.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val searchCardHeightRange = 64..280
internal val searchCardSpacingRange = 0..40
internal val searchCardFontRange = 0..200
internal val searchCardRadiusRange = 0..40

@Serializable
internal data class VerticalSearchSettings(
    val enabled: Boolean = true,
    val hideDiscover: Boolean = true,
    val showHistoryButton: Boolean = true,
    val cardRadiusDp: Int? = null,
    val cardHeightDp: Int = 132,
    val cardSpacingDp: Int = 3,
    val titleFontPercent: Int = 100,
    val metadataFontPercent: Int = 100,
    val showReleaseDate: Boolean = true,
    val showGenres: Boolean = true,
    val showImdb: Boolean? = true,
) {
    val useDiscover: Boolean get() = !enabled || !hideDiscover
    val useHistoryButton: Boolean get() = enabled && showHistoryButton

    fun withValidCardValues() = copy(
        cardRadiusDp = cardRadiusDp?.coerceIn(searchCardRadiusRange),
        cardHeightDp = cardHeightDp.coerceIn(searchCardHeightRange),
        cardSpacingDp = cardSpacingDp.coerceIn(searchCardSpacingRange),
        titleFontPercent = titleFontPercent.coerceIn(searchCardFontRange),
        metadataFontPercent = metadataFontPercent.coerceIn(searchCardFontRange),
    )
}

internal object AlwanSearchSettings {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _settings = MutableStateFlow(VerticalSearchSettings())
    val settings = _settings.asStateFlow()
    private var loaded = false
    private var legacyEnabled = true

    fun setLegacyEnabled(enabled: Boolean) {
        legacyEnabled = enabled
    }

    fun ensureLoaded() {
        if (!loaded) onProfileChanged()
    }

    fun onProfileChanged() {
        _settings.value = SearchHistoryStorage.loadLayout()?.let { payload ->
            runCatching { json.decodeFromString<VerticalSearchSettings>(payload).withValidCardValues() }.getOrNull()
        } ?: VerticalSearchSettings(enabled = legacyEnabled)
        loaded = true
    }

    fun update(transform: (VerticalSearchSettings) -> VerticalSearchSettings) {
        ensureLoaded()
        val next = transform(_settings.value).withValidCardValues()
        if (next == _settings.value) return
        SearchHistoryStorage.saveLayout(json.encodeToString(VerticalSearchSettings.serializer(), next))
        _settings.value = next
    }

    fun reset() = update { VerticalSearchSettings() }
}
