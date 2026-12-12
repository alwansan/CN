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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.settings.CinemanaSwitch
import com.nuvio.app.features.settings.SettingsGroup
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun PlayerScreenRuntime.RenderCinemanaSubtitleTools(
    previewLock: CinemanaPreviewTrackLock?,
    onPreviewLockChange: (CinemanaPreviewTrackLock?) -> Unit,
) {
    val workId = "$parentMetaType:$parentMetaId"
    val videoId = playbackSession.videoId
    val importError = stringResource(Res.string.cn_subtitle_import_error)
    var folder by remember(profileId, workId) { mutableStateOf(FollowedSubtitleFolder()) }
    var reload by remember(profileId, workId) { mutableIntStateOf(0) }
    var showFolderSettings by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var showCompactSettings by remember { mutableStateOf(false) }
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
    var appliedFile by remember(playerController, videoId) { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(followedSubtitle, importedSubtitles[videoId], playerController, playbackSnapshot.isLoading, videoId, reload) {
        val candidate = importedSubtitles[videoId] ?: followedSubtitle ?: return@LaunchedEffect
        if (playerController == null || playbackSnapshot.isLoading) return@LaunchedEffect
        val request = candidate.selectionKey to reload
        if (request == appliedFile) return@LaunchedEffect
        if (candidate.matchesSelection(selectedAddonSubtitleId) && appliedFile == null) {
            appliedFile = request
        } else if (!isUserExplicitSubtitleSelection ||
            attachedFollowedSubtitleUrl != null && selectedAddonSubtitleId == attachedFollowedSubtitleUrl
        ) {
            selectCinemanaSubtitle(CinemanaSubtitleChoice(external = candidate), manual = true)
            appliedFile = request
        }
    }

    val choices = cinemanaSubtitleChoices()
    val selected = choices.firstOrNull { choice -> isSubtitleChoiceSelected(choice) }
    val settings = playerSettingsUiState.cinemana
    if (showSubtitlePreview) {
        CinemanaSubtitlePreview(choices, selected, files, previewLock, onPreviewLockChange)
    }
    if (showQuickSubtitles) {
        val panelTitle = stringResource(Res.string.cn_subtitle_quick)
        val controls: @Composable () -> Unit = {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SubtitleToolRow(
                    stringResource(Res.string.compose_player_subtitles),
                    selected?.displayName() ?: stringResource(Res.string.cn_subtitle_none),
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
                    unrestricted = settings.unrestrictedSubtitleValues, minimum = 1,
                ) { PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.copy(fontSizeSp = it)) }
                SubtitleQuickValue(
                    stringResource(Res.string.cn_subtitle_offset), subtitleStyle.bottomOffset, -100..200, 5,
                    subtitleStyle.bottomOffset.toString(), unrestricted = settings.unrestrictedSubtitleValues,
                ) { PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.copy(bottomOffset = it)) }
                SubtitleQuickDelay(subtitleDelayMs, settings.unrestrictedSubtitleValues, ::setSubtitleDelay)
                SubtitleQuickValue(
                    stringResource(Res.string.cn_subtitle_line_spacing), subtitleStyle.appearance.lineSpacing,
                    -40..100, 1, "${subtitleStyle.appearance.lineSpacing}%",
                ) { value ->
                    PlayerSettingsRepository.setSubtitleStyle(
                        subtitleStyle.copy(appearance = subtitleStyle.appearance.copy(lineSpacing = value)),
                    )
                }
                SettingsGroup(isTablet = false) {
                    CinemanaSwitch(
                        Res.string.cn_subtitle_unrestricted, settings.unrestrictedSubtitleValues, false, divider = false,
                    ) { copy(unrestrictedSubtitleValues = it) }
                    CinemanaSwitch(Res.string.cn_subtitle_override_ass, settings.overrideAssDialogueStyle, false) {
                        copy(overrideAssDialogueStyle = it)
                    }
                }
                SubtitleAppearanceControls(subtitleStyle, 12.dp, PlayerSettingsRepository::setSubtitleStyle, quickControls = true)
                SubtitleTextAction(stringResource(Res.string.subtitle_reset_appearance), onClick = {
                    PlayerSettingsRepository.setSubtitleStyle(subtitleStyle.resetAppearance())
                })
                SubtitleQuickValue(
                    stringResource(Res.string.cn_subtitle_panel_transparency), settings.subtitlePanelTransparency,
                    0..100, 1, "${settings.subtitlePanelTransparency}%",
                ) { value -> PlayerSettingsRepository.updateCinemana { it.copy(subtitlePanelTransparency = value) } }
                SubtitleQuickValue(
                    stringResource(Res.string.cn_subtitle_panel_width), settings.subtitlePanelWidthPercent,
                    5..100, 1, "${settings.subtitlePanelWidthPercent}%",
                ) { value -> PlayerSettingsRepository.updateCinemana { it.copy(subtitlePanelWidthPercent = value) } }
            }
        }
        PlayerSidePanel(
            visible = true,
            onDismiss = { showCompactSettings = false; showQuickSubtitles = false },
            physicalRight = settings.subtitlePanelOnRight,
            widthFraction = settings.subtitlePanelWidthPercent / 100f,
            transparency = settings.subtitlePanelTransparency / 100f,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val panelWidth = maxWidth
                if (panelWidth < 150.dp) {
                    Box(
                        Modifier.fillMaxSize().semantics { contentDescription = panelTitle }
                            .clickable(role = Role.Button) { showCompactSettings = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (panelWidth < 44.dp) "⋮" else "SRT", color = MaterialTheme.colorScheme.onSurface)
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        PlayerPanelHeader(panelTitle, Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
                    }
                }
            }
        }
        if (showCompactSettings) {
            DialogSurface(onDismissRequest = { showCompactSettings = false }, title = panelTitle) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { controls() }
                DialogButtons {
                    DialogButton(text = stringResource(Res.string.action_done), onClick = { showCompactSettings = false })
                }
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
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DialogOption(
                    text = stringResource(Res.string.cn_subtitle_follow),
                    selected = folder.enabled,
                    onClick = {
                        if (folder.tree == null) files.chooseFolder() else folder = folder.copy(enabled = !folder.enabled)
                    },
                )
                SubtitleToolRow(stringResource(Res.string.cn_subtitle_folder), folder.name, files::chooseFolder)
                SubtitleQuickDelay(folder.delayMs, settings.unrestrictedSubtitleValues) { folder = folder.copy(delayMs = it) }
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
    if (requestedCinemanaSubtitle?.second?.external?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true) {
        requestedCinemanaSubtitle = null
        restoreCinemanaSubtitleOnNextController = false
    }
    if (attachedFollowedSubtitleUrl == null || selectedAddonSubtitleId != attachedFollowedSubtitleUrl) return
    selectCinemanaSubtitle(null, manual = false)
    isUserExplicitSubtitleSelection = false
    preferredSubtitleSelectionApplied = false
    refreshTracks()
}

private fun PlayerScreenRuntime.isSubtitleChoiceSelected(choice: CinemanaSubtitleChoice): Boolean =
    choice.external?.matchesSelection(selectedAddonSubtitleId)
        ?: (selectedAddonSubtitleId == null && choice.internal?.index == selectedSubtitleIndex)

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
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DialogOption(text = stringResource(Res.string.cn_subtitle_none), selected = selectedKey == null, onClick = { onSelect(null) })
            choices.forEach { choice ->
                DialogOption(
                    text = choice.displayName(),
                    selected = selectedKey == choice.key,
                    onClick = { onSelect(choice) },
                )
            }
        }
    }
}

@Composable
internal fun CinemanaSubtitleChoice.displayName(): String = when {
    isUserFile -> name
    identity.endsWith("|special") -> stringResource(Res.string.cn_subtitle_special)
    name.isBlank() || name.equals(language, ignoreCase = true) ||
        name.lowercase() in setOf("arabic", "english", "und", "unknown") -> languageLabelForCode(identity.substringBefore('|').ifBlank { "und" })
    else -> name
}

@Composable
private fun SubtitleQuickDelay(value: Int, unrestricted: Boolean, onChange: (Int) -> Unit) {
    SubtitleQuickValue(
        stringResource(Res.string.compose_player_subtitle_delay), value,
        SUBTITLE_DELAY_MIN_MS..SUBTITLE_DELAY_MAX_MS, SUBTITLE_DELAY_STEP_MS, formatSubtitleDelay(value),
        inputScale = 1000,
        unrestricted = unrestricted,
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
    unrestricted: Boolean = false,
    minimum: Int = Int.MIN_VALUE,
    onChange: (Int) -> Unit,
) {
    var edit by remember { mutableStateOf(false) }
    val bounds = if (unrestricted) minimum..Int.MAX_VALUE else range
    val update = { next: Long -> onChange(next.coerceIn(bounds.first.toLong(), bounds.last.toLong()).toInt()) }
    SubtitleStyleSection(title) {
        BoxWithConstraints {
            val slider: @Composable (Modifier) -> Unit = { modifier ->
                Slider(
                    value = value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()),
                    onValueChange = { update(((it / step).roundToInt() * step).toLong()) },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    modifier = modifier,
                )
            }
            val stepper: @Composable () -> Unit = {
                SubtitleStyleStepper(
                    value = display,
                    valueWidth = 59.dp,
                    onDecrease = { update(value.toLong() - step) },
                    onIncrease = { update(value.toLong() + step) },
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
        val number = input.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
            .replace(',', '.').replace('٫', '.').replace('−', '-').toDoubleOrNull()
            ?.times(inputScale)?.takeIf { it.isFinite() && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }
        DialogSurface(onDismissRequest = { edit = false }, title = title) {
            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true)
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_done), enabled = number != null, onClick = {
                    number?.let { update(it.roundToInt().toLong()) }
                    edit = false
                })
            }
        }
    }
}
