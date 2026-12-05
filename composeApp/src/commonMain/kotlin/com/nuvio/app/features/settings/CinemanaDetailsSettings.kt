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
import com.nuvio.app.features.details.CinemanaSimilarPreviewCounts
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
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_hero_metadata),
            checked = options.showHeroMetadata,
            enabled = options.layoutEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(showHeroMetadata = it)) },
        )
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_poster_preview),
            checked = options.posterPreviewEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(posterPreviewEnabled = it)) },
        )
        DetailsSizeSlider(Res.string.cn_details_action_size, options.actionPercent, 75..125, options.layoutEnabled) {
            update(options.copy(actionPercent = it))
        }
        DetailsSizeSlider(Res.string.cn_details_text_size, options.contentFontPercent, 75..150, options.layoutEnabled) {
            update(options.copy(contentFontPercent = it))
        }
        DetailsSizeSlider(Res.string.cn_details_title_size, options.titleFontPercent, 50..175, options.layoutEnabled) {
            update(options.copy(titleFontPercent = it))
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
        SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = stringResource(Res.string.cn_details_similar),
            checked = options.similarEnabled,
            isTablet = isTablet,
            onCheckedChange = { update(options.copy(similarEnabled = it)) },
        )
        if (options.similarEnabled) {
            SettingsGroupDivider(isTablet = isTablet)
            SettingsSwitchRow(
                title = stringResource(Res.string.cn_details_similar_horizontal),
                description = stringResource(Res.string.cn_details_similar_horizontal_description),
                checked = options.similarHorizontal,
                isTablet = isTablet,
                onCheckedChange = { update(options.copy(similarHorizontal = it)) },
            )
            if (!options.similarHorizontal) {
                SettingsGroupDivider(isTablet = isTablet)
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
