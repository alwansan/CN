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
import com.nuvio.app.features.search.AlwanSearchSettings
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerticalSearchSettingsSheet(isTablet: Boolean, onDismiss: () -> Unit) {
    val settings by AlwanSearchSettings.settings.collectAsStateWithLifecycle()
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
                    SettingsChipRow(
                        stringResource(Res.string.cn_search_card_radius),
                        stringResource(Res.string.cn_search_card_appearance_description), isTablet,
                    ) {
                        Chip(stringResource(Res.string.cn_search_follow_posters), settings.cardRadiusDp == null, {
                            AlwanSearchSettings.update { it.copy(cardRadiusDp = null) }
                        })
                        listOf(0, 4, 8, 12, 16, 24).forEach { radius ->
                            Chip("$radius dp", settings.cardRadiusDp == radius, {
                                AlwanSearchSettings.update { it.copy(cardRadiusDp = radius) }
                            })
                        }
                    }
                    SearchNumberOptions(
                        stringResource(Res.string.cn_search_card_spacing), settings.cardSpacingDp,
                        listOf(4, 8, 10, 14, 18), " dp", isTablet,
                    ) { spacing -> AlwanSearchSettings.update { it.copy(cardSpacingDp = spacing) } }
                    SearchNumberOptions(
                        stringResource(Res.string.cn_search_card_title_size), settings.titleFontPercent,
                        listOf(75, 90, 100, 115, 130, 150), "%", isTablet,
                    ) { size -> AlwanSearchSettings.update { it.copy(titleFontPercent = size) } }
                    SearchNumberOptions(
                        stringResource(Res.string.cn_search_card_metadata_size), settings.metadataFontPercent,
                        listOf(75, 90, 100, 115, 130, 150), "%", isTablet,
                    ) { size -> AlwanSearchSettings.update { it.copy(metadataFontPercent = size) } }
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

@Composable
private fun SearchNumberOptions(
    title: String, selected: Int, options: List<Int>, suffix: String, isTablet: Boolean, onSelected: (Int) -> Unit,
) {
    SettingsChipRow(title, "", isTablet) {
        options.forEach { value -> Chip("$value$suffix", selected == value, { onSelected(value) }) }
    }
}
