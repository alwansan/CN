package com.nuvio.app.features.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.features.details.CinemanaDetailsOptions
import com.nuvio.app.features.details.CinemanaEpisodeMotionSpeed
import com.nuvio.app.features.details.CinemanaEpisodeMotionStyle
import com.nuvio.app.features.details.CinemanaSectionOrder
import com.nuvio.app.features.details.CinemanaSimilarPreviewCounts
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.details.MetaScreenSectionKey
import com.nuvio.app.features.details.MetaScreenSettingsRepository
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaDetailsLayoutSettings(options: CinemanaDetailsOptions, isTablet: Boolean) {
    val update = MetaScreenSettingsRepository::setCinemanaOptions
    CinemanaDetailsSettingsDrawer(
        title = Res.string.cn_details_layout,
        description = Res.string.cn_details_layout_description,
        isTablet = isTablet,
    ) {
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_layout_enabled),
            checked = options.layoutEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(layoutEnabled = it)) },
        )
        SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_poster_preview),
            checked = options.posterPreviewEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(posterPreviewEnabled = it)) },
        )
        SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_season_presentation),
            description = stringResource(Res.string.cn_details_season_presentation_description),
            checked = options.seasonDetailsEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(seasonDetailsEnabled = it)) },
        )
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_episode_artwork),
            description = stringResource(Res.string.cn_details_episode_artwork_description),
            checked = options.episodeArtworkEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(episodeArtworkEnabled = it)) },
        )
        DetailsSizeSlider(Res.string.cn_details_title_size, options.titleFontPercent, 50..175, options.layoutEnabled) {
            update(options.copy(titleFontPercent = it))
        }
        DetailsSizeSlider(Res.string.cn_details_text_size, options.contentFontPercent, 75..150, options.layoutEnabled) {
            update(options.copy(contentFontPercent = it))
        }
    }
}

@Composable
internal fun CinemanaDetailsSectionSettings(options: CinemanaDetailsOptions, isTablet: Boolean) {
    val update = MetaScreenSettingsRepository::setCinemanaOptions
    CinemanaDetailsSettingsDrawer(
        title = Res.string.cn_details_sections,
        description = Res.string.cn_details_sections_description,
        isTablet = isTablet,
    ) {
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_sections_enabled),
            checked = options.sectionsEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(sectionsEnabled = it)) },
        )
        CinemanaSectionOrder.forEach { section ->
            SettingsGroupDivider(isTablet = isTablet)
            if (section != MetaScreenSectionKey.MORE_LIKE_THIS) {
                SettingsSwitchRow(
                    title = stringResource(section.titleRes),
                    description = stringResource(section.descriptionRes),
                    checked = section !in options.hiddenSections,
                    enabled = options.sectionsEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { visible ->
                        val hidden = if (visible) options.hiddenSections - section else options.hiddenSections + section
                        update(options.copy(hiddenSections = hidden))
                    },
                )
            }
            when (section) {
                MetaScreenSectionKey.ACTIONS -> {
                    DetailsSizeSlider(Res.string.cn_details_action_size, options.actionPercent, 75..125, options.layoutEnabled) {
                        update(options.copy(actionPercent = it))
                    }
                    SettingsSwitchRow(
                        title = stringResource(Res.string.cn_details_show_favorite), checked = options.showFavoriteButton,
                        isTablet = isTablet, onCheckedChange = { update(options.copy(showFavoriteButton = it)) },
                    )
                    SettingsSwitchRow(
                        title = stringResource(Res.string.cn_details_show_later), checked = options.showWatchLaterButton,
                        isTablet = isTablet, onCheckedChange = { update(options.copy(showWatchLaterButton = it)) },
                    )
                    SettingsSwitchRow(
                        title = stringResource(Res.string.cn_details_show_subscription), checked = options.showSubscriptionButton,
                        isTablet = isTablet, onCheckedChange = { update(options.copy(showSubscriptionButton = it)) },
                    )
                    SettingsSwitchRow(
                        title = stringResource(Res.string.cn_details_show_mark_watched), checked = options.showMarkWatched,
                        isTablet = isTablet, onCheckedChange = { update(options.copy(showMarkWatched = it)) },
                    )
                }
                MetaScreenSectionKey.OVERVIEW -> SettingsSwitchRow(
                    title = stringResource(Res.string.cn_details_hero_metadata),
                    checked = options.showHeroMetadata,
                    enabled = options.layoutEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { update(options.copy(showHeroMetadata = it)) },
                )
                MetaScreenSectionKey.EPISODES -> CinemanaEpisodeSettings(options, isTablet, update)
                MetaScreenSectionKey.MORE_LIKE_THIS -> CinemanaRecommendationSettings(options, isTablet, update)
                else -> Unit
            }
        }
    }
}

@Composable
private fun CinemanaEpisodeSettings(
    options: CinemanaDetailsOptions,
    isTablet: Boolean,
    update: (CinemanaDetailsOptions) -> Unit,
) {
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_episode_tap_select),
        description = stringResource(Res.string.cn_details_episode_tap_select_description),
        checked = options.episodeInfoTapSelects,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(episodeInfoTapSelects = it)) },
    )
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_episode_info),
        description = stringResource(Res.string.cn_details_episode_info_description),
        checked = options.episodeDetailsEnabled,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(episodeDetailsEnabled = it)) },
    )
    SettingsChipRow(
        title = stringResource(Res.string.settings_meta_episode_cards),
        description = stringResource(Res.string.settings_meta_episode_cards_description),
        isTablet = isTablet,
    ) {
        Chip(
            label = stringResource(Res.string.cn_details_use_general),
            selected = options.episodeCardStyle == null,
            onClick = { update(options.copy(episodeCardStyle = null)) },
        )
        MetaEpisodeCardStyle.entries.forEach { style ->
            Chip(
                label = stringResource(style.labelRes),
                selected = options.episodeCardStyle == style,
                onClick = { update(options.copy(episodeCardStyle = style)) },
            )
        }
    }
    CinemanaInheritedSwitch(
        title = Res.string.settings_episode_show_all,
        description = Res.string.settings_episode_show_all_description,
        value = options.episodeShowAll,
        isTablet = isTablet,
        onChange = { update(options.copy(episodeShowAll = it)) },
    )
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_center_episode_preview),
        description = stringResource(Res.string.cn_details_center_episode_preview_description),
        checked = options.centerEpisodePreview,
        enabled = options.episodeCardStyle != MetaEpisodeCardStyle.Horizontal && options.episodeShowAll != false,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(centerEpisodePreview = it)) },
    )
    SettingsGroupDivider(isTablet = isTablet)
    val motion = options.episodeMotion
    SettingsChipRow(
        title = stringResource(Res.string.cn_details_episode_motion),
        description = stringResource(Res.string.cn_details_episode_motion_description),
        isTablet = isTablet,
    ) {
        CinemanaEpisodeMotionStyle.entries.forEach { style ->
            val label = when (style) {
                CinemanaEpisodeMotionStyle.Slide -> Res.string.cn_details_episode_motion_slide
                CinemanaEpisodeMotionStyle.Fade -> Res.string.cn_details_episode_motion_fade
                CinemanaEpisodeMotionStyle.Off -> Res.string.cn_details_off
            }
            Chip(
                label = stringResource(label),
                selected = motion.style == style,
                onClick = { update(options.copy(episodeMotion = motion.copy(style = style))) },
            )
        }
    }
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_episode_selection_motion),
        description = stringResource(Res.string.cn_details_episode_selection_motion_description),
        checked = motion.animateSelection,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(episodeMotion = motion.copy(animateSelection = it))) },
    )
    if (motion.style != CinemanaEpisodeMotionStyle.Off || motion.animateSelection) {
        SettingsChipRow(
            title = stringResource(Res.string.cn_details_episode_motion_speed),
            description = stringResource(Res.string.cn_details_episode_motion_speed_description),
            isTablet = isTablet,
        ) {
            CinemanaEpisodeMotionSpeed.entries.forEach { speed ->
                val label = when (speed) {
                    CinemanaEpisodeMotionSpeed.Fast -> Res.string.cn_details_episode_motion_fast
                    CinemanaEpisodeMotionSpeed.Normal -> Res.string.cn_details_episode_motion_normal
                    CinemanaEpisodeMotionSpeed.Slow -> Res.string.cn_details_episode_motion_slow
                }
                Chip(
                    label = stringResource(label),
                    selected = motion.speed == speed,
                    onClick = { update(options.copy(episodeMotion = motion.copy(speed = speed))) },
                )
            }
        }
    }
    SettingsGroupDivider(isTablet = isTablet)
    CinemanaInheritedSwitch(
        title = Res.string.settings_meta_blur_unwatched_episodes,
        description = Res.string.settings_meta_blur_unwatched_episodes_description,
        value = options.blurUnwatchedEpisodes,
        isTablet = isTablet,
        onChange = { update(options.copy(blurUnwatchedEpisodes = it)) },
    )
}

@Composable
private fun CinemanaInheritedSwitch(
    title: StringResource,
    description: StringResource,
    value: Boolean?,
    isTablet: Boolean,
    onChange: (Boolean?) -> Unit,
) {
    SettingsChipRow(title = stringResource(title), description = stringResource(description), isTablet = isTablet) {
        Chip(
            label = stringResource(Res.string.cn_details_use_general),
            selected = value == null,
            onClick = { onChange(null) },
        )
        Chip(label = stringResource(Res.string.cn_details_on), selected = value == true, onClick = { onChange(true) })
        Chip(label = stringResource(Res.string.cn_details_off), selected = value == false, onClick = { onChange(false) })
    }
}

@Composable
private fun CinemanaRecommendationSettings(
    options: CinemanaDetailsOptions,
    isTablet: Boolean,
    update: (CinemanaDetailsOptions) -> Unit,
) {
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_similar),
        checked = options.similarEnabled,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(similarEnabled = it)) },
    )
    if (!options.similarEnabled) return
    SettingsSwitchRow(
        title = stringResource(Res.string.cn_details_similar_horizontal),
        description = stringResource(Res.string.cn_details_similar_horizontal_description),
        checked = options.similarHorizontal,
        isTablet = isTablet,
        onCheckedChange = { update(options.copy(similarHorizontal = it)) },
    )
    if (!options.similarHorizontal) {
        SettingsChipRow(
            title = stringResource(Res.string.cn_details_similar_count),
            description = stringResource(Res.string.cn_details_similar_count_description),
            isTablet = isTablet,
        ) {
            CinemanaSimilarPreviewCounts.forEach { count ->
                Chip(
                    label = count.toString(),
                    selected = options.similarPreviewCount == count,
                    onClick = { update(options.copy(similarPreviewCount = count)) },
                )
            }
        }
    }
}

@Composable
private fun CinemanaDetailsSettingsDrawer(
    title: StringResource,
    description: StringResource,
    isTablet: Boolean,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(isTablet = isTablet) {
        SettingsNavigationRow(
            title = stringResource(title),
            description = stringResource(description),
            isTablet = isTablet,
            trailingContent = {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                )
            },
            onClick = { expanded = !expanded },
        )
        AnimatedVisibility(visible = expanded) {
            Column {
                SettingsGroupDivider(isTablet = isTablet)
                content()
            }
        }
    }
}

@Composable
private fun DetailsSizeSlider(
    title: StringResource,
    percent: Int,
    range: IntRange,
    enabled: Boolean,
    onChanged: (Int) -> Unit,
) {
    var preview by rememberSaveable(percent) { mutableStateOf(percent.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
        Text("${stringResource(title)} · ${preview.roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = preview,
            onValueChange = { preview = it },
            onValueChangeFinished = { onChanged(preview.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            enabled = enabled,
        )
    }
}
