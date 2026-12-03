package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.FontArea
import com.nuvio.app.core.ui.FontSizeSettingsRepository
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private data class TextAreaDescription(
    val area: FontArea,
    val name: StringResource,
    val description: StringResource,
)

private val areas = listOf(
    TextAreaDescription(FontArea.GENERAL, Res.string.font_size_global, Res.string.font_size_global_desc),
    TextAreaDescription(FontArea.HOME, Res.string.font_size_home, Res.string.font_size_home_desc),
    TextAreaDescription(FontArea.SEARCH, Res.string.font_size_search, Res.string.font_size_search_desc),
    TextAreaDescription(FontArea.DETAILS, Res.string.font_size_details, Res.string.font_size_details_desc),
    TextAreaDescription(FontArea.EPISODES, Res.string.font_size_episodes, Res.string.font_size_episodes_desc),
    TextAreaDescription(FontArea.LIBRARY, Res.string.font_size_library, Res.string.font_size_library_desc),
    TextAreaDescription(FontArea.SETTINGS, Res.string.font_size_settings, Res.string.font_size_settings_desc),
    TextAreaDescription(FontArea.PROFILES, Res.string.font_size_profiles, Res.string.font_size_profiles_desc),
    TextAreaDescription(FontArea.PLAYER, Res.string.font_size_player, Res.string.font_size_player_desc),
)

internal fun LazyListScope.fontSizeSettingsContent(isTablet: Boolean) {
    item {
        SettingsSection(title = stringResource(Res.string.compose_settings_page_font_size), isTablet = isTablet) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(Res.string.font_size_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.nuvio.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                SettingsGroup(isTablet = isTablet) {
                    areas.forEachIndexed { index, entry ->
                        if (index != 0) SettingsGroupDivider(isTablet = isTablet)
                        FontAreaSlider(entry)
                    }
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.font_size_all_reset),
                        description = stringResource(Res.string.font_size_intro),
                        isTablet = isTablet,
                        onClick = { FontSizeSettingsRepository.reset() },
                    )
                }
            }
        }
    }
}

@Composable
private fun FontAreaSlider(entry: TextAreaDescription) {
    val colors = MaterialTheme.nuvio.colors
    val stored by remember {
        FontSizeSettingsRepository.ensureLoaded()
        FontSizeSettingsRepository.scales
    }.collectAsStateWithLifecycle()
    val percent = stored[entry.area] ?: FontSizeSettingsRepository.DEFAULT_PERCENT
    // Drag locally and persist once when released: avoid excessive disk operations and recompositions.
    var preview by remember(entry.area) { mutableFloatStateOf(percent.toFloat()) }
    var dragging by remember(entry.area) { mutableStateOf(false) }
    LaunchedEffect(percent) { if (!dragging) preview = percent.toFloat() }
    val value = if (dragging) preview else percent.toFloat()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(entry.name),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = "${value.roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
        }
        Text(
            text = stringResource(entry.description),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Slider(
            value = value.coerceIn(MIN_SIZE, MAX_SIZE),
            onValueChange = { dragging = true; preview = (it / 5f).roundToInt() * 5f },
            onValueChangeFinished = {
                dragging = false
                FontSizeSettingsRepository.setPercent(entry.area, preview.roundToInt())
            },
            valueRange = MIN_SIZE..MAX_SIZE,
            steps = ((FontSizeSettingsRepository.MAX_PERCENT - FontSizeSettingsRepository.MIN_PERCENT) / 5) - 1,
        )
    }
}

private val MIN_SIZE = FontSizeSettingsRepository.MIN_PERCENT.toFloat()
private val MAX_SIZE = FontSizeSettingsRepository.MAX_PERCENT.toFloat()
