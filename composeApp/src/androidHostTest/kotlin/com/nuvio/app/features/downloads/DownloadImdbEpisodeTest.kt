package com.nuvio.app.features.downloads

import com.nuvio.app.features.details.ImdbEpisodeApi
import com.nuvio.app.features.details.ImdbEpisodeApi.SeriesTitle
import com.nuvio.app.features.details.MetaDetailsParser
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DownloadImdbEpisodeTest {
    @Test
    fun resolvesCinemanaTitleWithMalLinkWithoutUsingWrongYearOrFilm() {
        val meta = MetaDetailsParser.parse(
            """{"meta":{"id":"alwan.cinemana:18395","type":"series","name":"ناروتو شيبودن",
                "website":"https://myanimelist.net/anime/1735","releaseInfo":"2007",
                "cinemana":{"en_title":"Naruto: Shippûden","other_title":"Naruto Shippuden"}}}""",
        )
        val candidates = listOf(
            SeriesTitle("tt111", "movie", "Naruto Shippuden", startYear = 2007),
            SeriesTitle("tt222", "tvSeries", "Naruto Shippuden", startYear = 2002),
            SeriesTitle("tt0988824", "tvSeries", "Naruto: Shippuden", "Naruto: Shippûden", 2007),
        )
        assertEquals("tt0988824", ImdbEpisodeApi.matchingSeriesId(meta.cinemanaOriginalTitles, 2007, candidates))
        assertNull(ImdbEpisodeApi.matchingSeriesId(
            meta.cinemanaOriginalTitles, 2007,
            candidates + SeriesTitle("tt333", "tvSeries", "Naruto Shippuden", startYear = 2007),
        ))
    }

    @Test
    fun parsesIndividualRatingsAndIgnoresInvalidOrOtherSeasonRows() {
        val page = Json { ignoreUnknownKeys = true }.decodeFromString<ImdbEpisodeApi.EpisodePage>(
            """{"episodes":[
                {"season":"1","episodeNumber":1,"rating":{"aggregateRating":8.2,"voteCount":2656}},
                {"season":"1","episodeNumber":2,"rating":{"aggregateRating":7.8}},
                {"season":"2","episodeNumber":1,"rating":{"aggregateRating":9.5}},
                {"season":"1","episodeNumber":3,"rating":{"aggregateRating":0}}
            ],"nextPageToken":"next"}""",
        )
        assertEquals(mapOf(1 to 8.2, 2 to 7.8), page.ratingsForSeason(1))
        assertEquals("next", page.nextPageToken)
    }
}
