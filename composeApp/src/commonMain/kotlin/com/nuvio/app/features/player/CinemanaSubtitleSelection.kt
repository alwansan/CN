package com.nuvio.app.features.player

internal const val CN_IMPORTED_SUBTITLE = "cn-import:"
internal const val CN_FOLLOWED_SUBTITLE = "cn-follow:"
internal const val CN_SUBTITLE_OFF = "off"

internal data class CinemanaSubtitleChoice(
    val internal: SubtitleTrack? = null,
    val external: AddonSubtitle? = null,
) {
    val language get() = internal?.language ?: external?.language.orEmpty()
    val name get() = internal?.label ?: external?.display.orEmpty()
    val key get() = external?.selectionKey ?: "track:${internal?.id}"
    val isUserFile get() = external?.id?.startsWith(CN_IMPORTED_SUBTITLE) == true ||
        external?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true
    val identity: String
        get() {
            val normalizedLanguage = SubtitleLanguageMatching.detectTrackLanguageVariant(language, name, key)
            val label = name.lowercase().trim()
            val style = when {
                Regex("special|مميز|مميّز").containsMatchIn(label) -> "special"
                Regex("enhanc|improv|محسن|محسّن").containsMatchIn(label) -> "enhanced"
                Regex("sdh|cc\\b").containsMatchIn(label) -> "sdh"
                normalizedLanguage.isBlank() || normalizedLanguage == "und" || normalizedLanguage == "unknown" -> label
                else -> ""
            }
            return "$normalizedLanguage|$style"
        }

    fun matchesLanguage(target: String): Boolean =
        internal?.let { subtitleTrackMatchesLanguage(it, target) }
            ?: external?.let { addonSubtitleMatchesLanguage(it, target) } ?: false
}

internal val PlayerScreenRuntime.playingLocalFile: Boolean
    get() = activeSourceUrl.isLocalSubtitleUri()

internal fun PlayerScreenRuntime.cinemanaSubtitleChoices(): List<CinemanaSubtitleChoice> {
    val direct = externalSubtitles.filter { !playingLocalFile || it.url.isLocalSubtitleUri() }
        .map { it.toAddonSubtitle().copy(language = it.containerLanguage ?: it.language) }
    val remote = addonSubtitles.takeUnless { playingLocalFile }.orEmpty()
    val embedded = (serverSubtitleTracks.ifEmpty { subtitleTracks })
        .map { CinemanaSubtitleChoice(internal = it) }
    val supplied = (direct + remote).distinctBy { it.url }.map { CinemanaSubtitleChoice(external = it) }
    val itemId = playbackSession.videoId
    val localChoices = listOfNotNull(importedSubtitles[itemId], followedSubtitle)
        .map { CinemanaSubtitleChoice(external = it) }
    return (localChoices + supplied).distinctBy { it.external?.url } + embedded
}

internal fun PlayerScreenRuntime.selectCinemanaSubtitle(choice: CinemanaSubtitleChoice?, manual: Boolean) {
    val controller = playerController?.takeIf { playerControllerSourceUrl == activeSourceUrl }
    val wasCustom = useCustomSubtitles
    val track = choice?.internal
    val external = choice?.external
    if (manual) {
        // A delayed carry-over must never replace a newer tap on the new engine.
        pendingEngineSwitchTrackPreference = pendingEngineSwitchTrackPreference?.copy(subtitleApplied = true)
        requestedCinemanaSubtitle = playbackSession.videoId to choice
        restoreCinemanaSubtitleOnNextController = controller == null
        isUserExplicitSubtitleSelection = true
        if (choice?.isUserFile != true && playerSettingsUiState.cinemana.rememberSubtitles) {
            PlayerSettingsRepository.updateCinemana { it.copy(rememberedSubtitle = choice?.identity ?: CN_SUBTITLE_OFF) }
        }
    }
    preferredSubtitleSelectionApplied = true
    if (track != null && serverSubtitleTracks.isNotEmpty()) {
        selectServerSubtitleTrack(track.index)
        return
    }
    selectedSubtitleIndex = track?.index ?: -1
    selectedAddonSubtitleId = external?.selectionKey
    attachedFollowedSubtitleUrl = external?.url?.takeIf { external.id.startsWith(CN_FOLLOWED_SUBTITLE) }
    useCustomSubtitles = external != null
    if (external != null) {
        if (controller != null) {
            if (choice?.isUserFile == true || !isUserExplicitSubtitleSelection) {
                controller.setSubtitleUri(external.url)
            } else {
                attachSelectedAddonSubtitleWithAutoSync(external.url)
            }
        }
    } else {
        if (wasCustom) controller?.clearExternalSubtitleAndSelect(selectedSubtitleIndex)
        else controller?.selectSubtitleTrack(selectedSubtitleIndex)
    }
    if (manual && choice?.isUserFile != true) {
        if (external != null) persistAddonSubtitlePreference(external) else persistInternalSubtitlePreference(track)
    }
    if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
    applyCinemanaSubtitleDelay()
}

/** Track IDs and URLs may change with quality. Keep the explicit intent on the same episode. */
internal fun findCinemanaSubtitleAfterSourceChange(
    previous: CinemanaSubtitleChoice,
    choices: List<CinemanaSubtitleChoice>,
): CinemanaSubtitleChoice? {
    val sameKind = choices.filter { (it.external != null) == (previous.external != null) }
    if (previous.isUserFile) return sameKind.firstOrNull { it.isUserFile && it.key == previous.key }
    return sameKind.firstOrNull { !it.isUserFile && it.key == previous.key && it.identity == previous.identity }
        ?: sameKind.firstOrNull { !it.isUserFile && it.identity == previous.identity && it.name.equals(previous.name, true) }
        ?: sameKind.singleOrNull { !it.isUserFile && it.identity == previous.identity }
}

internal fun PlayerScreenRuntime.restoreCinemanaSubtitleOnSourceIfNeeded(): Boolean {
    if (!restoreCinemanaSubtitleOnNextController) return false
    val request = requestedCinemanaSubtitle ?: return false
    if (playerController == null || playerControllerSourceUrl != activeSourceUrl || playbackSnapshot.isLoading) return true
    val previous = request.second
    val choice = previous?.let { findCinemanaSubtitleAfterSourceChange(it, cinemanaSubtitleChoices()) }
    if (previous != null && choice == null) {
        if (previous.isUserFile || (previous.internal != null && subtitleTracks.isEmpty()) || isLoadingAddonSubtitles ||
            (!playingLocalFile && addonSubtitleFetchKey != null && autoFetchedAddonSubtitlesForKey == null)
        ) return true
        restoreCinemanaSubtitleOnNextController = false
        return false
    }
    restoreCinemanaSubtitleOnNextController = false
    isUserExplicitSubtitleSelection = true
    selectCinemanaSubtitle(choice, manual = false)
    return true
}

internal fun PlayerScreenRuntime.applyCinemanaSubtitleDelay() {
    val effectiveDelay = subtitleDelayMs.toLong() +
        (if (attachedFollowedSubtitleUrl != null && selectedAddonSubtitleId == attachedFollowedSubtitleUrl) followedSubtitleDelayMs else 0)
    val limits = if (playerSettingsUiState.cinemana.unrestrictedSubtitleValues) Int.MIN_VALUE..Int.MAX_VALUE
        else SUBTITLE_DELAY_MIN_MS..SUBTITLE_DELAY_MAX_MS
    playerController?.setSubtitleDelayMs(effectiveDelay.coerceIn(limits.first.toLong(), limits.last.toLong()).toInt())
}
