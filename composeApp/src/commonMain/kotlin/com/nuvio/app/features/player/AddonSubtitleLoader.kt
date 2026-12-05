package com.nuvio.app.features.player

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.cinemana.CINEMANA_ADDON_ID
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.isCinemanaVideoId
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.encodeAddonPathSegment
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.cinemana.includeCinemanaSubtitle
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.streams.StreamBehaviorHints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_addon_subtitle_display_format
import org.jetbrains.compose.resources.getString

@Serializable
data class SubtitleAddonRequest(
    val url: String,
    val addonId: String,
    val addonName: String,
)

data class SubtitleRequestExtras(
    val filename: String? = null,
    val videoSize: Long? = null,
    val videoHash: String? = null,
) {
    fun toPathSegment(): String? = buildList {
        videoHash?.trim()?.takeIf(String::isNotBlank)?.let { hash ->
            add("videoHash=${hash.encodeAddonPathSegment()}")
        }
        videoSize?.takeIf { it > 0L }?.let { size ->
            add("videoSize=$size")
        }
        filename?.trim()?.takeIf(String::isNotBlank)?.let { name ->
            add("filename=${name.encodeAddonPathSegment()}")
        }
    }.joinToString(separator = "&").ifBlank { null }

    companion object {
        fun from(hints: StreamBehaviorHints): SubtitleRequestExtras? =
            SubtitleRequestExtras(
                filename = hints.filename,
                videoSize = hints.videoSize,
                videoHash = hints.videoHash,
            ).takeIf { it.toPathSegment() != null }

        /**
         * Creates extras from stream behavior hints with a filename fallback
         * derived from the playback URL (same pattern as NuvioTV's
         * `streamFilenameFromUrl`).
         */
        fun from(hints: StreamBehaviorHints, sourceUrl: String?): SubtitleRequestExtras? {
            val filename = hints.filename ?: sourceUrl?.let(::sourceFilenameFromUrl)
            return SubtitleRequestExtras(
                filename = filename,
                videoSize = hints.videoSize,
                videoHash = hints.videoHash,
            ).takeIf { it.toPathSegment() != null }
        }
    }
}

internal fun buildSubtitleRequestUrl(
    manifestUrl: String,
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras? = null,
): String = buildAddonResourceUrl(
    manifestUrl = manifestUrl,
    resource = "subtitles",
    type = canonicalSubtitleType(type),
    id = videoId,
    extraPathSegment = extras?.toPathSegment(),
)

internal fun addonSubtitleRequests(
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras? = null,
): List<SubtitleAddonRequest> = addonSubtitleRequests(type, videoId, extras, AddonRepository.uiState.value.addons)

internal fun addonSubtitleRequests(
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras?,
    addons: List<ManagedAddon>,
): List<SubtitleAddonRequest> {
    if (ServerItemRef.isServerId(videoId)) return emptyList()
    val requestType = canonicalSubtitleType(type)
    val cinemana = isCinemanaVideoId(videoId) && requestType in setOf("movie", "series")
    return addons.enabledAddons().mapNotNull { addon ->
        // Subtitle discovery only needs the native ID. It does not depend on
        // completion of manifest/catalogue discovery or on a video hash.
        if (addon.manifestUrl == CINEMANA_MANIFEST && cinemana) {
            return@mapNotNull SubtitleAddonRequest(
                url = buildSubtitleRequestUrl(CINEMANA_MANIFEST, requestType, videoId),
                addonId = CINEMANA_ADDON_ID,
                addonName = addon.manifest?.let { addon.displayTitle } ?: "سينمانا • Cinemana",
            )
        }
        val manifest = addon.manifest ?: return@mapNotNull null
        if (manifest.resources.none { resource ->
                (resource.name.equals("subtitles", true) || resource.name.equals("subtitle", true)) &&
                    resource.supportsSubtitleType(requestType, videoId)
            }) return@mapNotNull null
        SubtitleAddonRequest(
            url = buildSubtitleRequestUrl(
                manifest.transportUrl, requestType, videoId,
                extras.takeUnless { cinemana && manifest.id == CINEMANA_ADDON_ID },
            ),
            addonId = manifest.id,
            addonName = addon.displayTitle,
        )
    }
}

private val cinemanaSubtitleLog = Logger.withTag("CinemanaSubtitles")

internal suspend fun loadAddonSubtitles(
    requests: List<SubtitleAddonRequest>,
    onLoaded: (SubtitleAddonRequest, List<AddonSubtitle>) -> Unit = { _, _ -> },
): List<AddonSubtitle> = supervisorScope {
    requests.map { request ->
        async {
            val builtin = request.url.startsWith("https://cinemana.internal/")
            val subtitles = try {
                val result = withTimeoutOrNull(if (builtin) 20_000L else 10_000L) {
                    parseAddonSubtitles(fetchAddonResponseText(request.url), request)
                }
                if (builtin) {
                    if (result == null) cinemanaSubtitleLog.w { "Embedded lookup timed out" }
                    else cinemanaSubtitleLog.d { "Embedded lookup returned ${result.size} tracks" }
                }
                result.orEmpty()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (builtin) cinemanaSubtitleLog.w { "Embedded lookup failed: ${error::class.simpleName}" }
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            onLoaded(request, subtitles)
            subtitles
        }
    }.awaitAll().flatten()
}

private suspend fun parseAddonSubtitles(response: String, request: SubtitleAddonRequest): List<AddonSubtitle> {
    val subtitles = Json.parseToJsonElement(response).jsonObject["subtitles"]?.jsonArray.orEmpty()
    return subtitles.mapIndexedNotNull { index, element ->
        val obj = element as? JsonObject ?: return@mapIndexedNotNull null
        val url = obj.stringValue("url") ?: return@mapIndexedNotNull null
        val language = listOf("lang", "language", "languageCode", "locale", "label")
            .firstNotNullOfOrNull(obj::stringValue) ?: "unknown"
        val addonProvidedId = obj.stringValue("id")
        val cinemana = addonProvidedId?.startsWith("alwan.cinemana:subtitle:") == true
        val format = (obj["cinemana"] as? JsonObject)?.stringValue("extension")
        if (cinemana && !includeCinemanaSubtitle(url, format)) return@mapIndexedNotNull null
        AddonSubtitle(
            id = addonProvidedId ?: "${request.addonId}_$index",
            url = url,
            language = normalizeLanguageCode(language) ?: language,
            display = getString(
                Res.string.player_addon_subtitle_display_format,
                getLanguageLabelForCode(language),
                request.addonName,
            ),
            addonName = request.addonName,
            label = if (cinemana) format?.uppercase() else addonProvidedId?.takeIf { it != language && it != url },
            title = obj.stringValue("label")?.takeIf { cinemana && it.isNotBlank() },
        )
    }
}

private fun canonicalSubtitleType(type: String): String =
    if (type.equals("tv", ignoreCase = true)) "series" else type.lowercase()

private fun AddonResource.supportsSubtitleType(type: String, videoId: String): Boolean {
    val canonical = canonicalSubtitleType(type)
    val typeMatches = types.isEmpty() || types.any { canonicalSubtitleType(it).equals(canonical, ignoreCase = true) }
    return typeMatches && (idPrefixes.isEmpty() || idPrefixes.any { videoId.startsWith(it) })
}

private fun JsonObject.stringValue(name: String): String? =
    this[name]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
