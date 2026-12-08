package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.search.AlwanSearchSettings
import com.nuvio.app.features.search.searchCardFontRange
import com.nuvio.app.features.search.searchCardHeightRange
import com.nuvio.app.features.search.searchCardRadiusRange
import com.nuvio.app.features.search.searchCardSpacingRange
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerticalSearchSettingsSheet(isTablet: Boolean, onDismiss: () -> Unit) {
    val settings by AlwanSearchSettings.settings.collectAsStateWithLifecycle()
    val posterStyle = rememberPosterCardStyleUiState()
    var appearance by rememberSaveable { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(sheetState = sheet, onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item(key = "title") {
                Text(
                    stringResource(if (appearance) Res.string.cn_search_card_appearance else Res.string.cn_vertical_search),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (!appearance) item(key = "general") {
                Column {
                    SettingsSwitchRow(
                        stringResource(Res.string.cn_vertical_search_enable),
                        stringResource(Res.string.cn_vertical_search_enable_description),
                        settings.enabled, isTablet = isTablet,
                        onCheckedChange = { enabled -> AlwanSearchSettings.update { it.copy(enabled = enabled) } },
                    )
                    NuvioBottomSheetDivider()
                    SettingsSwitchRow(
                        stringResource(Res.string.cn_search_hide_discover),
                        stringResource(Res.string.cn_search_hide_discover_description),
                        settings.hideDiscover, enabled = settings.enabled, isTablet = isTablet,
                        onCheckedChange = { enabled -> AlwanSearchSettings.update { it.copy(hideDiscover = enabled) } },
                    )
                    NuvioBottomSheetDivider()
                    SettingsSwitchRow(
                        stringResource(Res.string.cn_search_show_history_button),
                        stringResource(Res.string.cn_search_show_history_description),
                        settings.showHistoryButton, enabled = settings.enabled, isTablet = isTablet,
                        onCheckedChange = { enabled -> AlwanSearchSettings.update { it.copy(showHistoryButton = enabled) } },
                    )
                    NuvioBottomSheetDivider()
                    SettingsNavigationRow(
                        stringResource(Res.string.cn_search_card_appearance),
                        stringResource(Res.string.cn_search_card_appearance_description),
                        enabled = settings.enabled, isTablet = isTablet, onClick = { appearance = true },
                    )
                }
            }
            if (appearance) item(key = "appearance") {
                Column {
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_search_card_height),
                        value = settings.cardHeightDp,
                        valueText = { "$it dp" },
                        valueRange = searchCardHeightRange,
                        step = 1,
                        isTablet = isTablet,
                        onValueChange = { height -> AlwanSearchSettings.update { it.copy(cardHeightDp = height) } },
                    )
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_search_card_spacing),
                        value = settings.cardSpacingDp,
                        valueText = { "$it dp" },
                        valueRange = searchCardSpacingRange,
                        step = 1,
                        isTablet = isTablet,
                        onValueChange = { spacing -> AlwanSearchSettings.update { it.copy(cardSpacingDp = spacing) } },
                    )
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_search_card_title_size),
                        value = settings.titleFontPercent,
                        valueText = { "$it%" },
                        valueRange = searchCardFontRange,
                        step = 1,
                        isTablet = isTablet,
                        onValueChange = { size -> AlwanSearchSettings.update { it.copy(titleFontPercent = size) } },
                    )
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_search_card_metadata_size),
                        value = settings.metadataFontPercent,
                        valueText = { "$it%" },
                        valueRange = searchCardFontRange,
                        step = 1,
                        isTablet = isTablet,
                        onValueChange = { size -> AlwanSearchSettings.update { it.copy(metadataFontPercent = size) } },
                    )
                    SettingsSwitchRow(
                        title = stringResource(Res.string.cn_search_follow_poster_corners),
                        checked = settings.cardRadiusDp == null,
                        isTablet = isTablet,
                        onCheckedChange = { follow ->
                            AlwanSearchSettings.update { it.copy(cardRadiusDp = posterStyle.cornerRadiusDp.takeUnless { follow }) }
                        },
                    )
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_search_card_radius),
                        value = settings.cardRadiusDp ?: posterStyle.cornerRadiusDp,
                        valueText = { "$it dp" },
                        valueRange = searchCardRadiusRange,
                        step = 1,
                        isTablet = isTablet,
                        enabled = settings.cardRadiusDp != null,
                        onValueChange = { radius -> AlwanSearchSettings.update { it.copy(cardRadiusDp = radius) } },
                    )
                    SettingsSwitchRow(
                        stringResource(Res.string.cn_search_show_release), checked = settings.showReleaseDate, isTablet = isTablet,
                        onCheckedChange = { enabled -> AlwanSearchSettings.update { it.copy(showReleaseDate = enabled) } },
                    )
                    SettingsSwitchRow(
                        stringResource(Res.string.cn_search_show_genres), checked = settings.showGenres, isTablet = isTablet,
                        onCheckedChange = { enabled -> AlwanSearchSettings.update { it.copy(showGenres = enabled) } },
                    )
                    SettingsChipRow(stringResource(Res.string.cn_search_show_imdb), "", isTablet) {
                        listOf(
                            Res.string.cn_search_follow_posters to null,
                            Res.string.cn_search_show to true,
                            Res.string.cn_search_hide to false,
                        ).forEach { (label, value) ->
                            Chip(stringResource(label), settings.showImdb == value, {
                                AlwanSearchSettings.update { it.copy(showImdb = value) }
                            })
                        }
                    }
                }
            }
            item(key = "done") {
                NuvioPrimaryButton(
                    text = stringResource(if (appearance) Res.string.action_back else Res.string.action_done),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    onClick = { if (appearance) appearance = false else onDismiss() },
                )
            }
        }
    }
}
