package com.nuvio.app.features.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.settings.SettingsChipRow
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSliderRow
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class DownloadSettingsPage(val title: StringResource) {
    Root(Res.string.cn_download_settings),
    Cinemana(Res.string.cn_download_transfer_settings),
    Items(Res.string.cn_download_item_settings),
    Groups(Res.string.cn_download_group_settings),
    Sort(Res.string.cn_download_sort_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadPresentationSheet(
    settings: DownloadsPresentation,
    update: ((DownloadsPresentation) -> DownloadsPresentation) -> Unit,
    onDismiss: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(DownloadSettingsPage.Root) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        key(page) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tablet = maxWidth >= 600.dp
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    Text(stringResource(page.title), Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.titleLarge)
                    when (page) {
                        DownloadSettingsPage.Root -> DownloadSettingsPage.entries.drop(1).forEach { section ->
                            SettingsNavigationRow(stringResource(section.title), description = null, isTablet = tablet, onClick = { page = section })
                        }
                        DownloadSettingsPage.Cinemana -> {
                            CinemanaDownloadControls()
                            val openFailed = stringResource(Res.string.downloads_open_directory_failed)
                            TextButton(onClick = {
                                if (!DownloadsPlatformDownloader.openDownloadsDirectory()) NuvioToastController.show(openFailed)
                            }) { Text(stringResource(Res.string.downloads_open_directory)) }
                        }
                        DownloadSettingsPage.Items -> {
                            SettingsSliderRow(
                                stringResource(Res.string.cn_download_item_height), settings.itemHeight, { "$it dp" },
                                72..240, 1, tablet, onValueChange = { height -> update { it.copy(itemHeight = height) } },
                            )
                            SettingsSliderRow(
                                stringResource(Res.string.cn_search_card_spacing), settings.itemSpacing, { "$it dp" },
                                0..40, 1, tablet, onValueChange = { gap -> update { it.copy(itemSpacing = gap) } },
                            )
                            SettingsSliderRow(
                                stringResource(Res.string.cn_scrollbar_opacity), settings.itemScrollbarOpacity.coerceIn(0, 100),
                                { "$it%" }, 0..100, 1, tablet,
                                onValueChange = { opacity -> update { it.copy(itemScrollbarOpacity = opacity) } },
                            )
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_show_artwork), checked = settings.showArtwork,
                                isTablet = tablet, onCheckedChange = { show -> update { it.copy(showArtwork = show) } },
                            )
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_show_episode), checked = settings.showEpisode,
                                isTablet = tablet, onCheckedChange = { show -> update { it.copy(showEpisode = show) } },
                            )
                            SettingsChipRow(stringResource(Res.string.cn_download_episode_rating), "", tablet) {
                                listOf(
                                    DownloadEpisodeRating.White to Res.string.cn_rating_white,
                                    DownloadEpisodeRating.Yellow to Res.string.cn_rating_yellow,
                                    DownloadEpisodeRating.Disabled to Res.string.cn_rating_disabled,
                                ).forEach { (appearance, label) ->
                                    Chip(stringResource(label), settings.episodeRating == appearance,
                                        { update { it.copy(episodeRating = appearance) } })
                                }
                            }
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_show_status), checked = settings.showStatus,
                                isTablet = tablet, onCheckedChange = { show -> update { it.copy(showStatus = show) } },
                            )
                        }
                        DownloadSettingsPage.Groups -> {
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_group_horizontal), checked = settings.horizontalGroups,
                                isTablet = tablet, onCheckedChange = { horizontal -> update { it.copy(horizontalGroups = horizontal) } },
                            )
                            SettingsSliderRow(
                                stringResource(Res.string.cn_download_group_columns), settings.groupColumns, { it.toString() },
                                1..4, 1, tablet, enabled = !settings.horizontalGroups,
                                onValueChange = { columns -> update { it.copy(groupColumns = columns) } },
                            )
                            SettingsSliderRow(
                                stringResource(Res.string.cn_download_group_art_size), settings.groupArtSize, { "$it dp" },
                                80..240, 1, tablet, onValueChange = { size -> update { it.copy(groupArtSize = size) } },
                            )
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_show_artwork), checked = settings.showGroupArtwork,
                                isTablet = tablet, onCheckedChange = { show -> update { it.copy(showGroupArtwork = show) } },
                            )
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_group_stats), checked = settings.showGroupStats,
                                isTablet = tablet, onCheckedChange = { show -> update { it.copy(showGroupStats = show) } },
                            )
                        }
                        DownloadSettingsPage.Sort -> {
                            SettingsChipRow(stringResource(Res.string.cn_download_sort_settings), "", tablet) {
                                listOf(
                                    DownloadSort.Date to Res.string.cn_download_sort_date,
                                    DownloadSort.Title to Res.string.cn_download_sort_title,
                                    DownloadSort.Episode to Res.string.cn_download_sort_episode,
                                    DownloadSort.Size to Res.string.cn_download_sort_size,
                                ).forEach { (sort, label) ->
                                    Chip(stringResource(label), settings.sort == sort, { update { it.copy(sort = sort) } })
                                }
                            }
                            SettingsSwitchRow(
                                stringResource(Res.string.cn_download_sort_ascending),
                                stringResource(Res.string.cn_download_sort_applies),
                                settings.ascending, isTablet = tablet,
                                onCheckedChange = { ascending -> update { it.copy(ascending = ascending) } },
                            )
                        }
                    }
                    NuvioPrimaryButton(
                        text = stringResource(if (page == DownloadSettingsPage.Root) Res.string.action_done else Res.string.action_back),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        onClick = { if (page == DownloadSettingsPage.Root) onDismiss() else page = DownloadSettingsPage.Root },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupEditor(group: DownloadGroup?, onDismiss: () -> Unit, onSave: (DownloadGroupInfo) -> Unit) {
    var name by rememberSaveable(group?.id) { mutableStateOf(group?.title.orEmpty()) }
    var artwork by rememberSaveable(group?.id) { mutableStateOf(group?.info?.artwork.orEmpty()) }
    var note by rememberSaveable(group?.id) { mutableStateOf(group?.info?.note.orEmpty()) }
    val cover = artwork.trim()
    val validCover = cover.isEmpty() || cover.startsWith("https://") || cover.startsWith("http://")
    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(if (group == null) Res.string.cn_download_group_create else Res.string.cn_download_group_edit),
                style = MaterialTheme.typography.titleLarge)
            NuvioInputField(name, { name = it.take(100) }, stringResource(Res.string.cn_download_group_name))
            NuvioInputField(artwork, { artwork = it.take(2000) }, stringResource(Res.string.cn_download_group_artwork))
            NuvioInputField(note, { note = it.take(240) }, stringResource(Res.string.cn_download_group_note))
            NuvioPrimaryButton(
                text = stringResource(Res.string.action_done),
                enabled = name.isNotBlank() && validCover,
                onClick = { onSave(DownloadGroupInfo(name.trim(), cover, note.trim())) },
            )
        }
    }
}
