package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.settings.SettingsSliderRow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaPreviewText.previewStyle(base: TextStyle): TextStyle =
    base.copy(
        fontSize = sizeSp.sp,
        lineHeight = (sizeSp * 1.3f).sp,
        fontFamily = if (fontId == "default") base.fontFamily else rememberSubtitleFontFamily(fontId),
    )

internal fun opaquePreviewColor(argb: Int?, fallback: Color): Color =
    (argb?.let { Color(it) } ?: fallback).copy(alpha = 1f)

@Composable
internal fun CinemanaSubtitlePreviewSettings(appearance: CinemanaPreviewAppearance, onDismiss: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    var fontsExpanded by remember { mutableStateOf(false) }
    fun update(change: CinemanaPreviewAppearance.() -> CinemanaPreviewAppearance) {
        PlayerSettingsRepository.updateCinemana { it.copy(subtitlePreview = it.subtitlePreview.change()) }
    }

    PlayerSidePanel(visible = true, onDismiss = onDismiss, physicalRight = true, width = 480.dp) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayerPanelHeader(stringResource(Res.string.cn_subtitle_preview_settings)) {
                PlayerDialogButton(stringResource(Res.string.action_done), onDismiss)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSliderRow(
                    title = stringResource(Res.string.cn_subtitle_preview_transparency),
                    value = appearance.transparency, valueText = { "$it%" }, valueRange = 0..100,
                    step = 1, isTablet = false, onValueChange = { value -> update { copy(transparency = value) } },
                )
                SettingsSliderRow(
                    title = stringResource(Res.string.cn_subtitle_preview_width),
                    value = appearance.widthPercent, valueText = { "$it%" }, valueRange = 0..100,
                    step = 1, isTablet = false, onValueChange = { value -> update { copy(widthPercent = value) } },
                )
                SubtitleColorControl(
                    stringResource(Res.string.settings_playback_subtitle_background_color),
                    opaquePreviewColor(appearance.background, colors.surfaceElevated),
                ) { color -> update { copy(background = color.toArgb()) } }
                DialogOption(
                    text = stringResource(Res.string.cn_subtitle_preview_fonts),
                    selected = false,
                    onClick = { fontsExpanded = !fontsExpanded },
                    leading = { Icon(if (fontsExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null) },
                )
                AnimatedVisibility(fontsExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PreviewFontSettings(stringResource(Res.string.cn_subtitle_preview_title), appearance.title, colors.textPrimary) { change ->
                            update { copy(title = title.change()) }
                        }
                        PreviewFontSettings(stringResource(Res.string.cn_subtitle_preview_dialogue), appearance.dialogue, colors.textPrimary) { change ->
                            update { copy(dialogue = dialogue.change()) }
                        }
                        PreviewFontSettings(stringResource(Res.string.cn_subtitle_preview_time), appearance.time, colors.textSecondary) { change ->
                            update { copy(time = time.change()) }
                        }
                    }
                }
                SubtitleTextAction(stringResource(Res.string.compose_player_reset), onClick = { update { CinemanaPreviewAppearance() } })
            }
        }
    }
}

@Composable
private fun PreviewFontSettings(
    label: String,
    settings: CinemanaPreviewText,
    fallback: Color,
    update: (CinemanaPreviewText.() -> CinemanaPreviewText) -> Unit,
) {
    var chooseFont by remember { mutableStateOf(false) }
    SubtitleStyleSection(label) {
        DialogOption(
            text = stringResource(Res.string.subtitle_font),
            description = subtitleFontLabel(settings.fontId),
            selected = false,
            onClick = { chooseFont = true },
        )
        SettingsSliderRow(
            title = stringResource(Res.string.compose_player_font_size),
            value = settings.sizeSp,
            valueText = { stringResource(Res.string.compose_player_font_size_value, it) },
            valueRange = 10..48, step = 1, isTablet = false,
            onValueChange = { size -> update { copy(sizeSp = size) } },
        )
        SubtitleColorControl(stringResource(Res.string.compose_player_color), opaquePreviewColor(settings.color, fallback)) { color ->
            update { copy(color = color.toArgb()) }
        }
    }
    if (chooseFont) {
        SubtitleFontPicker(settings.fontId, onSelect = { id ->
            update { copy(fontId = id) }
            chooseFont = false
        }, onDismiss = { chooseFont = false })
    }
}
