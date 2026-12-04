package com.nuvio.app.features.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.withCustomPosterUrls
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.CinemanaBuiltinSettings
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class CinemanaHomeOptions(
    val enabled: Boolean = false,
    val featured: Boolean = true,
    val featuredMetadata: Boolean = true,
    val shelves: Boolean = true,
    val groups: Boolean = true,
    val featuredTitle: Boolean = true,
)

internal data class CinemanaHomeFeed(
    val hero: List<MetaPreview> = emptyList(),
    val groups: List<HomeCatalogSection> = emptyList(),
    val recent: HomeCatalogSection? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
) {
    fun shelves(showGroups: Boolean): List<HomeCatalogSection> {
        // Cinemana previews the last five native groups below its landscape shelves.
        val rails = if (showGroups) groups.dropLast((groups.size - 2).coerceIn(0, 5)) else groups
        return rails.take(2) + listOfNotNull(recent) + rails.drop(2)
    }
}

@Composable
internal fun rememberCinemanaHomeFeed(enabled: Boolean, profileId: Int, retry: Int): CinemanaHomeFeed {
    val options by CinemanaBuiltinSettings.options.collectAsStateWithLifecycle()
    var feed by remember(enabled, profileId, options.language, options.level) { mutableStateOf(CinemanaHomeFeed()) }
    ScreenActivityEffect(enabled, profileId, options.language, options.level, retry) { active ->
        if (!active || !enabled) return@ScreenActivityEffect
        while (true) {
            try {
                val payload = withTimeoutOrNull(40_000) { fetchBuiltinCinemana("https://cinemana.internal/native/home.json") }
                feed = if (payload == null) {
                    feed.copy(loading = false, failed = true)
                } else {
                    parseCinemanaHome(
                        payload, feed, CustomPosterUrlRepository.patternForScreen(CustomPosterScreen.HOME),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                feed = feed.copy(loading = false, failed = true)
            }
            delay(if (feed.failed) 60_000 else 5 * 60_000)
        }
    }
    return feed
}

internal fun parseCinemanaHome(
    payload: String,
    previous: CinemanaHomeFeed,
    artworkPattern: String = "",
): CinemanaHomeFeed {
    val root = Json.parseToJsonElement(payload).jsonObject
    fun parseItems(metas: JsonArray): List<MetaPreview> =
        HomeCatalogParser.parseCatalog(JsonObject(mapOf("metas" to metas)).toString())
    fun parseSection(value: JsonObject): HomeCatalogSection? {
        val id = value["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("cinemana-home-") } ?: return null
        val name = value["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
        val items = parseItems(value["metas"] as? JsonArray ?: return null).withCustomPosterUrls(artworkPattern)
        if (items.isEmpty()) return null
        val paginated = value["paginated"]?.jsonPrimitive?.booleanOrNull == true
        return HomeCatalogSection(
            key = id,
            title = name,
            subtitle = "",
            addonName = "Cinemana",
            target = CatalogTarget.Addon(CINEMANA_MANIFEST, "mixed", id, supportsPagination = paginated),
            items = items,
            hasMore = paginated,
        )
    }
    val hero = (root["hero"] as? JsonArray)?.let(::parseItems)
    val groups = (root["groups"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseSection) }
    val recent = (root["recent"] as? JsonObject)?.let(::parseSection)
    return CinemanaHomeFeed(
        hero = hero ?: previous.hero,
        groups = groups ?: previous.groups,
        recent = if ("recent" in root) recent else previous.recent,
        loading = false,
        failed = hero == null || groups == null || "recent" !in root,
    )
}
