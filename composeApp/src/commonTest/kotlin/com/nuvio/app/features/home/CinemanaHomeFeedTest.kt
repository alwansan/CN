package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CinemanaHomeFeedTest {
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
