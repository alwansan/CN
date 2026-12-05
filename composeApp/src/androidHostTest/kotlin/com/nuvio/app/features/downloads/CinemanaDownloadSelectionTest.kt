package com.nuvio.app.features.downloads

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.CinemanaBatchChoice
import com.nuvio.app.features.cinemana.cinemanaDownloadCode
import com.nuvio.app.features.cinemana.cinemanaDownloadEpisodes
import com.nuvio.app.features.cinemana.cinemanaEpisodeRange
import com.nuvio.app.features.cinemana.cinemanaQualityHeights
import com.nuvio.app.features.cinemana.cinemanaSingleDownloadChoices
import com.nuvio.app.features.cinemana.pickCinemanaBatchStream
import com.nuvio.app.features.cinemana.parseCinemanaDownloadStreams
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
    fun duplicateProviderVariantWithTwoMirrorsStillOffersOneQuality() {
        val streams = parseCinemanaDownloadStreams(
            """{"streams":[
                {"url":"https://a.example/e.mp4","cinemana":{"id":1,"resolution":"720p","height":720}},
                {"url":"https://b.example/e.mp4","cinemana":{"id":1,"resolution":"720p","height":720}}
            ]}""",
        )
        assertEquals(listOf(720), streams.map { it.cinemanaHeight })
        assertEquals("https://a.example/e.mp4", streams.single().playableDirectUrl)
    }

    @Test
    fun brokenLinksPreferFreshSignatureThenSameQualityAndKeepQueueIdentity() {
        val streams = StreamParser.parse(
            """{"streams":[
                {"url":"https://media.example/e.mp4?token=old","cinemana":{"id":1,"resolution":"720p","height":720}},
                {"url":"https://media.example/1080.mp4","cinemana":{"id":2,"resolution":"1080p","height":1080}},
                {"url":"https://mirror.example/episode.mp4","cinemana":{"id":3,"resolution":"720p","height":720}},
                {"url":"https://media.example/e.mp4?token=fresh","cinemana":{"id":1,"resolution":"720p","height":720}}
            ]}""",
            "Cinemana", CINEMANA_STREAM_ADDON_ID,
        )
        val old = checkNotNull(streams.first().playableDirectUrl)
        val fresh = checkNotNull(streams.last().playableDirectUrl)
        val saved = downloadItem(old, "original-download").copy(
            cinemanaVariantKey = streams.first().cinemanaVariantKey, streamTitle = "سينمانا • 720p", cinemanaProfile = 2,
            sourceHeaders = emptyMap(),
        )
        val rejected = listOf(sourceFingerprint(old))
        assertEquals(saved.copy(sourceUrl = fresh), chooseCinemanaReplacement(saved, streams, rejected))
        val replacement = chooseCinemanaReplacement(saved, streams, rejected + sourceFingerprint(fresh))
        assertEquals(saved.copy(sourceUrl = "https://mirror.example/episode.mp4"), replacement)
        assertNull(chooseCinemanaReplacement(saved, streams.take(2), rejected))
    }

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
        assertEquals(2..7, cinemanaEpisodeRange(" ٢  ۷ "))
        assertEquals(2..7, cinemanaEpisodeRange("2 - 7"))
        assertEquals(12..12, cinemanaEpisodeRange("١٢"))
        assertNull(cinemanaEpisodeRange("8-3"))
        assertNull(cinemanaEpisodeRange("2-4-7"))
        assertNull(cinemanaEpisodeRange("2 4 7"))
        assertNull(cinemanaEpisodeRange("7 2"))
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
        assertEquals(listOf(1080, 720), cinemanaQualityHeights((streams + streams).asSequence()))
        assertNull(CinemanaBatchChoice(episode(1, 1, 1), 900, exactHeight = true).selectStream(streams))
        assertEquals(720, CinemanaBatchChoice(episode(1, 1, 1), 720, exactHeight = true).selectStream(streams)?.cinemanaHeight)
    }

    @Test
    fun singleDownloadSortsUniqueQualitiesAndKeepsOriginalStreamMetadata() {
        val streams = StreamParser.parse(
            """{"streams":[
                {"url":"https://example.com/360.mp4","cinemana":{"resolution":"360p","height":360}},
                {"url":"https://example.com/1080.mp4","cinemana":{"resolution":"1080p","height":1080}},
                {"url":"https://example.com/1080.mkv","cinemana":{"resolution":"1080p","height":1080,"container":"mkv"}},
                {"url":"https://example.com/original.mp4","cinemana":{"resolution":"Original","height":0}},
                {"url":"https://example.com/720.mp4","cinemana":{"resolution":"720p","height":720}}
            ]}""",
            "Cinemana",
            CINEMANA_STREAM_ADDON_ID,
        )
        val choices = cinemanaSingleDownloadChoices(streams)
        assertEquals(listOf(1080, 720, 360, null), choices.map { it.cinemanaHeight })
        assertEquals(listOf(streams[1], streams[4], streams[0], streams[3]), choices)
    }

    @Test
    fun singleDownloadLabelsContainOnlyPaddedSeasonAndEpisodeNumbers() {
        assertEquals("S01 E01", episode(1, 1, 1).cinemanaDownloadCode())
        assertEquals("S00 E125", episode(2, 0, 125).cinemanaDownloadCode())
        assertEquals("E03", episode(3, 1, 3).copy(season = null).cinemanaDownloadCode())
        assertNull(episode(4, 1, null).cinemanaDownloadCode())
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
            providerTrackId = "alwan.cinemana:subtitle:8d80ed939ab547c55ce1",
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
