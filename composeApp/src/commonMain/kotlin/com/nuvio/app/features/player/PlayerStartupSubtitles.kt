package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.cinemana.includeCinemanaSubtitle

internal fun String.isLocalSubtitleUri(): Boolean {
    val trimmed = trim()
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "")
        .lowercase()
    return when {
        scheme == "file" || scheme == "content" || scheme == "android.resource" -> true
        ':' !in trimmed && trimmed.startsWith("/") -> true
        else -> false
    }
}

internal fun StreamSubtitle.toAddonSubtitle(): AddonSubtitle = AddonSubtitle(
    id = providerTrackId ?: url,
    url = url,
    language = language,
    display = name?.takeIf { it.isNotBlank() } ?: language,
    addonName = if (providerTrackId != null) "Cinemana" else name,
    title = name.takeIf { providerTrackId != null },
    label = subtitleFormat?.uppercase().takeIf { providerTrackId != null },
)

internal fun mergeStreamAndAddonSubtitles(
    addonSubtitles: List<AddonSubtitle>,
    streamSubtitles: List<StreamSubtitle>,
): List<AddonSubtitle> {
    val remoteStreamSubtitles = streamSubtitles.filter {
        !it.url.isLocalSubtitleUri() &&
            (it.providerTrackId == null || includeCinemanaSubtitle(it.url, it.subtitleFormat))
    }
    if (remoteStreamSubtitles.isEmpty()) return addonSubtitles
    return (remoteStreamSubtitles.map { it.toAddonSubtitle() } + addonSubtitles)
        .distinctBy { if (it.id.startsWith("alwan.cinemana:subtitle:")) it.id else "${it.id}|${it.url}" }
}
