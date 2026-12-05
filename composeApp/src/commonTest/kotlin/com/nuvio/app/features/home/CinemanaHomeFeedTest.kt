package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CinemanaHomeFeedTest {
    @Test
    fun newProfilesUseTheRequestedCinemanaHomeDefaults() {
        val options = CinemanaHomeOptions.Default
        assertTrue(options.enabled && options.featured && options.shelves && options.groups)
        assertFalse(options.featuredTitle || options.featuredMetadata)
    }
    @Test
    fun refreshesAfterExpiryAndKeepsShelvesIfTheRequestFails() = runTest {
        val clock = TestTimeSource()
        val source = CinemanaHomeSource(profileId = 1, language = "ar", level = "0")
        var requests = 0
        val store = CinemanaHomeFeedStore(clock) {
            check(++requests == 1) { "Provider unavailable" }
            """
            {"hero":[],"groups":[{"id":"cinemana-home-group-51","name":"Shelf",
             "metas":[{"id":"alwan.cinemana:11","type":"movie","name":"Title"}]}],"recent":{}}
            """.trimIndent()
        }
        store.refresh(source, artworkPattern = "")
        val shelves = store.snapshot.value.forSource(source).groups
        assertEquals("Shelf", shelves.single().title)
        assertTrue(store.snapshot.value.forSource(source.copy(profileId = 2)).groups.isEmpty())
        clock += 2.minutes
        assertEquals(3.minutes, store.refresh(source, artworkPattern = ""))
        assertEquals(1, requests)
        clock += 3.minutes
        assertEquals(1.minutes, store.refresh(source, artworkPattern = ""))
        assertEquals(2, requests)
        assertEquals(shelves, store.snapshot.value.forSource(source).groups)
        store.clear()
        assertTrue(store.snapshot.value.forSource(source).groups.isEmpty())
    }

    @Test
    fun retainsTitleForExistingSettingsAndPersistsTheIndependentSwitch() {
        val existing = Json.decodeFromString<CinemanaHomeOptions>("""{"enabled":true,"featuredMetadata":true}""")
        assertTrue(existing.featuredTitle)
        val hidden = existing.copy(featuredTitle = false)
        assertEquals(hidden, Json.decodeFromString<CinemanaHomeOptions>(Json.encodeToString(hidden)))
    }

    @Test
    fun keepsNativeTitlesKindsAndLandscapeArtworkAcrossPartialRefreshes() {
        val feed = parseCinemanaHome(
            """
            {
              "hero":[{"id":"alwan.cinemana:11","type":"movie","name":"عرض",
                       "banner":"https://example.test/cover.jpg","poster":"https://example.test/poster.jpg"}],
              "groups":[{"id":"cinemana-home-group-51","name":"عالم الشعوذة 4K","paginated":true,
                         "metas":[{"id":"alwan.cinemana:11","type":"movie","name":"عرض"},
                                  {"id":"alwan.cinemana:12","type":"series","name":"مسلسل"}]}],
              "recent":{"id":"cinemana-home-recent","name":"أضيف مؤخراً","metas":[]}
            }
            """.trimIndent(),
            CinemanaHomeFeed(),
        )
        val group = feed.groups.single()
        assertEquals("عالم الشعوذة 4K", group.title)
        assertEquals(listOf("movie", "series"), group.items.map(MetaPreview::type))
        assertEquals("mixed", (group.target as CatalogTarget.Addon).contentType)
        assertTrue(group.target.supportsPagination)
        assertEquals("https://example.test/cover.jpg", feed.hero.single().banner)
        val partial = parseCinemanaHome("""{"hero":[]}""", feed)
        assertEquals(emptyList(), partial.hero)
        assertEquals(feed.groups, partial.groups)
        assertTrue(partial.failed)
    }
}
