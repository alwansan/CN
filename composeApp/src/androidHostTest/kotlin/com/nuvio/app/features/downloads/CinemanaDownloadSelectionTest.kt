package com.nuvio.app.features.downloads

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.cinemanaDownloadEpisodes
import com.nuvio.app.features.cinemana.cinemanaEpisodeRange
import com.nuvio.app.features.cinemana.pickCinemanaBatchStream
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.filterEpisodesByNumber
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.StreamSubtitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CinemanaDownloadSelectionTest {
    @Test
    fun showAllSearchUnderstandsArabicAndPersianEpisodeNumbers() {
        val episodes = listOf(episode(1, 1, 1), episode(2, 1, 12), episode(3, 2, 12), episode(4, 2, null))
        assertEquals(episodes, filterEpisodesByNumber(episodes, " "))
        assertEquals(episodes.subList(1, 3), filterEpisodesByNumber(episodes, "١٢"))
        assertEquals(episodes.subList(1, 3), filterEpisodesByNumber(episodes, "۱۲"))
        assertEquals(emptyList(), filterEpisodesByNumber(episodes, "1x"))
    }

    @Test
    fun rangesAcceptLocalizedDigitsAndRejectReversedOrMalformedInput() {
        assertEquals(3..8, cinemanaEpisodeRange("٣–۸"))
        assertEquals(12..12, cinemanaEpisodeRange("١٢"))
        assertNull(cinemanaEpisodeRange("8-3"))
        assertNull(cinemanaEpisodeRange("2-4-7"))
        assertNull(cinemanaEpisodeRange(""))
    }

    @Test
    fun batchUsesProviderIdentityAndDoesNotExceedChosenQuality() {
        val streams = StreamParser.parse(
            """{"streams":[
                {"url":"https://example.com/b.mp4","cinemana":{"resolution":"720p","height":720}},
                {"url":"https://example.com/a.mp4","cinemana":{"resolution":"1080p","height":1080}},
                {"url":"https://example.com/c.mp4","cinemana":{"resolution":"Original","height":0}}
            ]}""",
            "Cinemana",
            CINEMANA_STREAM_ADDON_ID,
        )
        assertEquals(1080, pickCinemanaBatchStream(streams, null)?.cinemanaHeight)
        assertEquals(720, pickCinemanaBatchStream(streams, 900)?.cinemanaHeight)
        assertNull(pickCinemanaBatchStream(streams, 480))
        assertNull(streams.last().cinemanaHeight)
        assertEquals(3, streams.map { it.cinemanaVariantKey }.distinct().size)
    }

    @Test
    fun batchListsAvailableEpisodesOnceAndOrdersBySeasonAndNumber() {
        val first = episode(5, 1, 3)
        val second = episode(6, 2, 1)
        val meta = MetaDetails(
            "alwan.cinemana:100", "series", "Cinemana fixture",
            videos = listOf(second, first, first.copy(title = "Duplicate"),
                episode(7, 1, 1).copy(available = false), episode(8, 1, 2).copy(id = "foreign")),
        )
        assertEquals(listOf(first, second), meta.cinemanaDownloadEpisodes())
    }

    @Test
    fun renewsTheLegacyTrackUrlWithoutChangingTheSavedMuxPlan() {
        val old = StreamSubtitle(
            url = "https://example.com/ar.srt?token=old",
            language = "ara",
            providerTrackId = "alwan.cinemana:subtitle:8d80ed939ab547c55ce1b",
            containerLanguage = "ara",
            subtitleFormat = "srt",
        )
        val fresh = old.copy(
            url = "https://example.com/ar.srt?token=new",
            providerTrackId = "alwan.cinemana:subtitle:corrected",
        )
        val english = fresh.copy(url = "https://example.com/en.srt", language = "eng", containerLanguage = "eng")
        assertEquals(
            listOf(old.copy(url = fresh.url)),
            refreshCinemanaSubtitleSources("alwan.cinemana:101909", listOf(old), listOf(fresh, english)),
        )
        assertNull(
            refreshCinemanaSubtitleSources("alwan.cinemana:101909", listOf(old), listOf(english)),
        )
        assertNull(
            refreshCinemanaSubtitleSources(
                "alwan.cinemana:101909", listOf(old), listOf(fresh, fresh.copy(providerTrackId = "another")),
            ),
        )
    }

    private fun episode(id: Int, season: Int, number: Int?) =
        MetaVideo("alwan.cinemana:$id", "Episode $id", season = season, episode = number)
}
