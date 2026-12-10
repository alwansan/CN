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
    get() = activeSourceUrl.startsWith("file:", ignoreCase = true) ||
        activeSourceUrl.startsWith("content:", ignoreCase = true)

internal fun PlayerScreenRuntime.cinemanaSubtitleChoices(): List<CinemanaSubtitleChoice> {
    val direct = externalSubtitles.map { streamSubtitle ->
        val name = streamSubtitle.name?.takeIf { it.isNotBlank() } ?: streamSubtitle.language
        AddonSubtitle(
            id = streamSubtitle.providerTrackId ?: streamSubtitle.url,
            url = streamSubtitle.url,
            language = streamSubtitle.containerLanguage ?: streamSubtitle.language,
            display = name,
        )
    }
    val remote = addonSubtitles.takeUnless { playingLocalFile }.orEmpty()
    val embedded = (serverSubtitleTracks.ifEmpty { subtitleTracks })
        .map { CinemanaSubtitleChoice(internal = it) }
    val supplied = (direct + remote).distinctBy { it.url }.map { CinemanaSubtitleChoice(external = it) }
    val itemId = playbackSession.videoId
    val localChoices = listOfNotNull(importedSubtitles[itemId], followedSubtitle)
        .map { CinemanaSubtitleChoice(external = it) }
    // Engines may list the same sidecar in their native track list. Keep embedded tracks
    // with distinct labels/variants while avoiding a second entry for a known sidecar.
    return localChoices + supplied + embedded.filterNot { builtIn ->
        supplied.any { external -> external.name.equals(builtIn.name, true) && external.identity == builtIn.identity }
    }
}

internal fun PlayerScreenRuntime.selectCinemanaSubtitle(choice: CinemanaSubtitleChoice?, manual: Boolean) {
    val previousSelection = selectedAddonSubtitleId
    val wasCustom = useCustomSubtitles
    val track = choice?.internal
    val external = choice?.external
    if (manual) {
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
    useCustomSubtitles = external != null
    if (external != null) {
        if (previousSelection != external.selectionKey || !wasCustom) {
            if (choice?.isUserFile == true) {
                playerController?.setSubtitleUri(external.url)
            } else {
                attachSelectedAddonSubtitleWithAutoSync(external.url)
            }
        }
    } else {
        if (wasCustom) playerController?.clearExternalSubtitleAndSelect(selectedSubtitleIndex)
        else playerController?.selectSubtitleTrack(selectedSubtitleIndex)
    }
    if (manual && choice?.isUserFile != true) {
        if (external != null) persistAddonSubtitlePreference(external) else persistInternalSubtitlePreference(track)
    }
    if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
    applyCinemanaSubtitleDelay()
}

internal fun PlayerScreenRuntime.applyCinemanaSubtitleDelay() {
    val selected = selectedAddonSubtitle
    val effectiveDelay = if (selected?.id?.startsWith(CN_FOLLOWED_SUBTITLE) == true) {
        subtitleDelayMs + followedSubtitleDelayMs
    } else subtitleDelayMs
    playerController?.setSubtitleDelayMs(effectiveDelay.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS))
}
