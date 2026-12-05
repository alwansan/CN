package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.ThemeSettingsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Each area is a coherent family of text elements. 100 keeps Nuvio's native typography. */
enum class FontArea(val key: String) {
    GENERAL("general"), HOME("home"), SEARCH("search"), DETAILS("details"),
    EPISODES("episodes"), LIBRARY("library"), SETTINGS("settings"),
    PROFILES("profiles"), PLAYER("player")
}

object FontSizeSettingsRepository {
    const val DEFAULT_PERCENT = 100
    const val MIN_PERCENT = 10
    const val MAX_PERCENT = 200
    private val state = MutableStateFlow<Map<FontArea, Int>>(emptyMap())
    val scales: StateFlow<Map<FontArea, Int>> = state.asStateFlow()
    private var loaded = false

    fun ensureLoaded() { if (!loaded) reload() }
    fun reload() {
        loaded = true
        val persisted = ThemeSettingsStorage.loadFontSizeOverrides().orEmpty()
        state.value = parse(persisted)
    }
    fun percent(area: FontArea) = state.value[area] ?: DEFAULT_PERCENT
    fun setPercent(area: FontArea, percentage: Int) {
        ensureLoaded()
        val bounded = percentage.coerceIn(MIN_PERCENT, MAX_PERCENT)
        val next = state.value.toMutableMap().apply {
            if (bounded == DEFAULT_PERCENT) remove(area) else put(area, bounded)
        }
        if (next == state.value) return
        state.value = next
        ThemeSettingsStorage.saveFontSizeOverrides(serialize(next))
    }
    fun reset() {
        state.value = emptyMap()
        ThemeSettingsStorage.saveFontSizeOverrides("")
    }
    fun parse(raw: String): Map<FontArea, Int> = buildMap {
        raw.split(';').forEach { entry ->
            val parts = entry.split('=')
            if (parts.size != 2) return@forEach
            val area = FontArea.entries.firstOrNull { it.key == parts[0] } ?: return@forEach
            val size = parts[1].toIntOrNull() ?: return@forEach
            if (size in MIN_PERCENT..MAX_PERCENT && size != DEFAULT_PERCENT) put(area, size)
        }
    }
    fun serialize(values: Map<FontArea, Int>): String = FontArea.entries.mapNotNull { area ->
        values[area]?.takeIf { it != DEFAULT_PERCENT && it in MIN_PERCENT..MAX_PERCENT }
            ?.let { "${area.key}=$it" }
    }.joinToString(";")
}

/** Scales font rendering, not dp layout or assets. Children immediately react to saved changes. */
@Composable
fun FontScaleRegion(area: FontArea, content: @Composable () -> Unit) {
    val factors by remember {
        FontSizeSettingsRepository.ensureLoaded()
        FontSizeSettingsRepository.scales
    }.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val factor = (factors[area] ?: 100) / 100f
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * factor),
        content = content,
    )
}
