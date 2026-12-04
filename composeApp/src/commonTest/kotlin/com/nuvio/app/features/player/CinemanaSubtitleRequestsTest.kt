package com.nuvio.app.features.player

import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CinemanaSubtitleRequestsTest {
    @Test
    fun buildsTheEmbeddedRequestBeforeManifestDiscoveryAndWithoutVideoExtras() {
        val extras = SubtitleRequestExtras(filename = "Episode.mp4", videoHash = "abc", videoSize = 1024)
        val addons = listOf(ManagedAddon(manifestUrl = CINEMANA_MANIFEST, isRefreshing = true))
        val request = addonSubtitleRequests("tv", "alwan.cinemana:3072530", extras, addons).single()
        assertEquals("https://cinemana.internal/subtitles/series/alwan.cinemana%3A3072530.json", request.url)
    }

    @Test
    fun respectsDisabledAddonAndDoesNotMatchForeignIds() {
        val builtin = ManagedAddon(manifestUrl = CINEMANA_MANIFEST)
        assertTrue(addonSubtitleRequests("movie", "tt1457767", null, listOf(builtin)).isEmpty())
        assertTrue(addonSubtitleRequests("movie", "alwan.cinemana:101909", null, listOf(builtin.copy(enabled = false))).isEmpty())
    }
}
