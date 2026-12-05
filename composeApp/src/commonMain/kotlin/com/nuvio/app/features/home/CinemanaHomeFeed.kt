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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Serializable
data class CinemanaHomeOptions(
    val enabled: Boolean = false,
    val featured: Boolean = true,
    val featuredMetadata: Boolean = true,
    val shelves: Boolean = true,
    val groups: Boolean = true,
    val featuredTitle: Boolean = true,
) {
    companion object {
        internal val Default = CinemanaHomeOptions(enabled = true, featuredMetadata = false, featuredTitle = false)
    }
}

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

internal data class CinemanaHomeSource(val profileId: Int, val language: String, val level: String)

internal class CinemanaHomeFeedSnapshot(
    val source: CinemanaHomeSource? = null,
    val feed: CinemanaHomeFeed = CinemanaHomeFeed(),
    val refreshAt: TimeMark? = null,
) {
    fun forSource(source: CinemanaHomeSource): CinemanaHomeFeed =
        if (this.source == source) feed else CinemanaHomeFeed()
}

// Like Nuvio's HomeRepository, hold the loaded rows beyond the life of the navigation entry.
internal class CinemanaHomeFeedStore(
    private val clock: TimeSource = TimeSource.Monotonic,
    private val fetch: suspend () -> String,
) {
    private val refreshLock = Mutex()
    private val current = MutableStateFlow(CinemanaHomeFeedSnapshot())
    val snapshot = current.asStateFlow()

    fun clear() {
        current.value = CinemanaHomeFeedSnapshot()
    }

    suspend fun refresh(
        source: CinemanaHomeSource,
        artworkPattern: String,
        force: Boolean = false,
    ): Duration = refreshLock.withLock {
        val saved = current.value
        if (!force && saved.source == source) {
            val remaining = saved.refreshAt?.let { -it.elapsedNow() } ?: Duration.ZERO
            if (remaining > Duration.ZERO) return@withLock remaining
        }

        val previous = saved.forSource(source)
        val feed = try {
            val payload = withTimeoutOrNull(40_000) { fetch() }
            if (payload == null) {
                previous.copy(loading = false, failed = true)
            } else {
                withContext(Dispatchers.Default) { parseCinemanaHome(payload, previous, artworkPattern) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            previous.copy(loading = false, failed = true)
        }
        currentCoroutineContext().ensureActive()
        val interval = if (feed.failed) 1.minutes else 5.minutes
        // A profile or account reset during a request must not restore the old snapshot.
        if (current.compareAndSet(saved, CinemanaHomeFeedSnapshot(source, feed, clock.markNow() + interval))) {
            interval
        } else {
            Duration.ZERO
        }
    }
}

internal val cinemanaHomeFeedStore = CinemanaHomeFeedStore {
    fetchBuiltinCinemana("https://cinemana.internal/native/home.json")
}

@Composable
internal fun rememberCinemanaHomeFeed(
    enabled: Boolean,
    profileId: Int,
    retry: Int,
    store: CinemanaHomeFeedStore = cinemanaHomeFeedStore,
): CinemanaHomeFeed {
    val options by CinemanaBuiltinSettings.options.collectAsStateWithLifecycle()
    val source = CinemanaHomeSource(profileId, options.language, options.level)
    val snapshot by store.snapshot.collectAsStateWithLifecycle()
    var lastRetry by remember(source) { mutableStateOf(retry) }
    ScreenActivityEffect(enabled, source, retry, store) { active ->
        if (!active || !enabled) return@ScreenActivityEffect
        val pattern = CustomPosterUrlRepository.patternForScreen(CustomPosterScreen.HOME)
        val force = retry != lastRetry
        lastRetry = retry
        delay(store.refresh(source, pattern, force))
        while (true) delay(store.refresh(source, pattern))
    }
    return snapshot.forSource(source)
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
