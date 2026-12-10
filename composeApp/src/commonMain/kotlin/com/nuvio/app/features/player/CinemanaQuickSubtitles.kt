package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.ui.NuvioToastController
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun PlayerScreenRuntime.RenderCinemanaSubtitleTools() {
    val workId = "$parentMetaType:$parentMetaId"
    val videoId = playbackSession.videoId
    val importError = stringResource(Res.string.cn_subtitle_import_error)
    var folder by remember(profileId, workId) { mutableStateOf(FollowedSubtitleFolder()) }
    var reload by remember(profileId, workId) { mutableIntStateOf(0) }
    var showFolderSettings by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var loadedFolder by remember(profileId, workId) { mutableStateOf(false) }
    var lookingForSubtitle by remember { mutableStateOf(false) }
    var requestedImportVideoId by remember(profileId, workId) { mutableStateOf<String?>(null) }
    var pendingImport by remember(profileId, workId) { mutableStateOf<Pair<String, AddonSubtitle>?>(null) }
    val files = rememberCinemanaSubtitleFiles(
        onImported = { subtitle ->
            val targetId = requestedImportVideoId
            if (subtitle == null) {
                NuvioToastController.show(importError)
            } else if (targetId != null) {
                importedSubtitles = importedSubtitles + (targetId to subtitle)
                pendingImport = targetId to subtitle
                if (targetId == videoId) selectCinemanaSubtitle(CinemanaSubtitleChoice(external = subtitle), manual = true)
            }
        },
        onFolderChosen = { tree, name ->
            folder = folder.copy(tree = tree, name = name, enabled = true)
            reload++
        },
    )
    LaunchedEffect(files, profileId, workId, videoId) {
        if (videoId !in importedSubtitles) {
            files?.loadImported(workId, videoId)?.let { importedSubtitles = importedSubtitles + (videoId to it) }
        }
    }
    LaunchedEffect(files, profileId, workId, pendingImport) {
        val (id, subtitle) = pendingImport ?: return@LaunchedEffect
        files?.saveImported(workId, id, subtitle)
        pendingImport = null
    }
    LaunchedEffect(files, profileId, workId) {
        folder = files?.load(workId) ?: FollowedSubtitleFolder()
        loadedFolder = true
    }
    LaunchedEffect(files, folder, loadedFolder, profileId, workId) {
        if (loadedFolder) files?.save(workId, folder)
        followedSubtitleDelayMs = folder.delayMs
        applyCinemanaSubtitleDelay()
    }
    LaunchedEffect(files, folder.tree, folder.enabled, videoId, activeSeasonNumber, activeEpisodeNumber, reload) {
        followedSubtitle = null
        val episode = activeEpisodeNumber ?: return@LaunchedEffect
        if (files == null || !folder.enabled || folder.tree == null) {
            clearFollowedSubtitleSelection()
            return@LaunchedEffect
        }
        lookingForSubtitle = true
        try {
            followedSubtitle = files.find(folder, activeSeasonNumber, episode, reload)
            if (followedSubtitle == null) clearFollowedSubtitleSelection()
        } finally {
            lookingForSubtitle = false
        }
    }
    LaunchedEffect(followedSubtitle, importedSubtitles[videoId], playerController, playbackSnapshot.isLoading, videoId) {
        val candidate = importedSubtitles[videoId] ?: followedSubtitle ?: return@LaunchedEffect
        if (playerController == null || playbackSnapshot.isLoading) return@LaunchedEffect
        if (!isUserExplicitSubtitleSelection || attachedFollowedSubtitleUrl != null && selectedAddonSubtitleId == attachedFollowedSubtitleUrl) {
            selectCinemanaSubtitle(CinemanaSubtitleChoice(external = candidate), manual = true)
        }
    }

    val choices = cinemanaSubtitleChoices()
    val selected = choices.firstOrNull { choice -> isSubtitleChoiceSelected(choice) }
    if (showSubtitlePreview) {
        CinemanaSubtitlePreview(choices, selected, files)
    }
    if (showQuickSubtitles) {
        PlayerSidePanel(
            visible = true,
            onDismiss = { showQuickSubtitles = false },
            physicalRight = playerSettingsUiState.cinemana.subtitlePanelOnRight,
            halfWidth = true,
        ) {
            PlayerPanelHeader(stringResource(Res.string.cn_subtitle_quick))
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SubtitleToolRow(
                    stringResource(Res.string.compose_player_subtitles),
                    selected?.name ?: stringResource(Res.string.cn_subtitle_none),
                ) { showTracks = true }
                if (files != null) {
                    SubtitleToolRow(stringResource(Res.string.cn_subtitle_import), importedSubtitles[videoId]?.display) {
                        requestedImportVideoId = videoId
                        files.chooseFile()
                    }
                    if (isSeries) {
                        SubtitleToolRow(
                            stringResource(Res.string.cn_subtitle_follow),
                            folder.name?.takeIf { folder.enabled },
                        ) { showFolderSettings = true }
                    }
                }
                SubtitleQuickValue(
                    stringResource(Res.string.compose_player_font_size), subtitleStyle.fontSizeSp,
                    subtitleFontSizeRangeSp, 1, stringResource(Res.string.compose_player_font_size_value, subtitleStyle.fontSizeSp),
                ) { PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.copy(fontSizeSp = it)) }
                SubtitleQuickValue(
                    stringResource(Res.string.cn_subtitle_offset), subtitleStyle.bottomOffset, -100..200, 5,
                    subtitleStyle.bottomOffset.toString(),
                ) { PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.copy(bottomOffset = it)) }
                SubtitleQuickDelay(subtitleDelayMs, ::setSubtitleDelay)
                SubtitleAppearanceControls(subtitleStyle, 12.dp, PlayerSettingsRepository::setSubtitleStyle, quickControls = true)
                SubtitleTextAction(stringResource(Res.string.subtitle_reset_appearance), onClick = {
                    PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.resetAppearance())
                })
            }
        }
    }
    if (showQuickSubtitles && showTracks) {
        CinemanaSubtitleTrackDialog(
            choices = choices,
            selectedKey = selected?.key,
            onDismiss = { showTracks = false },
            onSelect = {
                selectCinemanaSubtitle(it, manual = true)
                showTracks = false
            },
        )
    }
    if (files != null && showQuickSubtitles && showFolderSettings) {
        DialogSurface(
            title = stringResource(Res.string.cn_subtitle_follow),
            onDismissRequest = { showFolderSettings = false },
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                DialogOption(
                    text = stringResource(Res.string.cn_subtitle_follow),
                    selected = folder.enabled,
                    onClick = {
                        if (folder.tree == null) files.chooseFolder() else folder = folder.copy(enabled = !folder.enabled)
                    },
                )
                SubtitleToolRow(stringResource(Res.string.cn_subtitle_folder), folder.name, files::chooseFolder)
                SubtitleQuickDelay(folder.delayMs) { folder = folder.copy(delayMs = it) }
                SubtitleTextAction(stringResource(Res.string.cn_subtitle_rescan), onClick = { reload++ })
                Text(stringResource(when {
                    lookingForSubtitle -> Res.string.cn_subtitle_scanning
                    followedSubtitle == null -> Res.string.cn_subtitle_no_match
                    else -> Res.string.cn_subtitle_matched
                }))
                followedSubtitle?.let { Text(it.display) }
                SubtitleTextAction(stringResource(Res.string.cn_subtitle_forget), onClick = {
                    clearFollowedSubtitleSelection()
                    folder = FollowedSubtitleFolder()
                })
            }
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_done), onClick = { showFolderSettings = false })
            }
        }
    }
}

private fun PlayerScreenRuntime.clearFollowedSubtitleSelection() {
    if (attachedFollowedSubtitleUrl == null || selectedAddonSubtitleId != attachedFollowedSubtitleUrl) return
    selectCinemanaSubtitle(null, manual = false)
    isUserExplicitSubtitleSelection = false
    preferredSubtitleSelectionApplied = false
    refreshTracks()
}

private fun PlayerScreenRuntime.isSubtitleChoiceSelected(choice: CinemanaSubtitleChoice): Boolean =
    choice.external?.matchesSelection(selectedAddonSubtitleId) ?: (choice.internal?.index == selectedSubtitleIndex)

@Composable
private fun SubtitleToolRow(title: String, value: String?, onClick: () -> Unit) {
    DialogOption(
        text = title,
        selected = false,
        description = value,
        marqueeDescription = true,
        onClick = onClick,
    )
}

@Composable
internal fun CinemanaSubtitleTrackDialog(
    choices: List<CinemanaSubtitleChoice>,
    selectedKey: String?,
    onDismiss: () -> Unit,
    onSelect: (CinemanaSubtitleChoice?) -> Unit,
) {
    DialogSurface(onDismissRequest = onDismiss, title = stringResource(Res.string.compose_player_subtitles)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            DialogOption(text = stringResource(Res.string.cn_subtitle_none), selected = selectedKey == null, onClick = { onSelect(null) })
            choices.forEach { choice ->
                val special = choice.identity.endsWith("|special") && !choice.isUserFile
                DialogOption(
                    text = if (special) stringResource(Res.string.cn_subtitle_special) else choice.name,
                    selected = selectedKey == choice.key,
                    onClick = { onSelect(choice) },
                )
            }
        }
    }
}

@Composable
private fun SubtitleQuickDelay(value: Int, onChange: (Int) -> Unit) {
    SubtitleQuickValue(
        stringResource(Res.string.compose_player_subtitle_delay), value,
        SUBTITLE_DELAY_MIN_MS..SUBTITLE_DELAY_MAX_MS, SUBTITLE_DELAY_STEP_MS, formatSubtitleDelay(value),
        inputScale = 1000,
        onChange = onChange,
    )
    SubtitleTextAction(stringResource(Res.string.compose_player_reset), onClick = { onChange(0) })
}

@Composable
private fun SubtitleQuickValue(
    title: String,
    value: Int,
    range: IntRange,
    step: Int,
    display: String,
    inputScale: Int = 1,
    onChange: (Int) -> Unit,
) {
    var edit by remember { mutableStateOf(false) }
    val update = { next: Int -> onChange(next.coerceIn(range)) }
    SubtitleStyleSection(title) {
        BoxWithConstraints {
            val slider: @Composable (Modifier) -> Unit = { modifier ->
                Slider(
                    value = value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()),
                    onValueChange = { update((it / step).roundToInt() * step) },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    modifier = modifier,
                )
            }
            val stepper: @Composable () -> Unit = {
                SubtitleStyleStepper(
                    value = display,
                    valueWidth = 59.dp,
                    onDecrease = { update(value - step) },
                    onIncrease = { update(value + step) },
                    onValueClick = { edit = true },
                )
            }
            if (maxWidth >= 265.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    slider(Modifier.weight(1f))
                    stepper()
                }
            } else Column {
                slider(Modifier.fillMaxWidth())
                stepper()
            }
        }
    }
    if (edit) {
        var input by remember { mutableStateOf(if (inputScale == 1) "$value" else "${value.toDouble() / inputScale}") }
        val number = input.trim().replace(',', '.').toDoubleOrNull()?.takeIf(Double::isFinite)
        DialogSurface(onDismissRequest = { edit = false }, title = title) {
            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true)
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_done), enabled = number != null, onClick = {
                    number?.let { update((it * inputScale).coerceIn(range.first.toDouble(), range.last.toDouble()).roundToInt()) }
                    edit = false
                })
            }
        }
    }
}
