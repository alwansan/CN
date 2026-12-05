package com.nuvio.app.features.search

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlwanSearchFiltersTest {
    private val data = listOf(
        AlwanSearchResult(MetaPreview(id="a",type="series",name="A",imdbRating="8.6",genres=listOf("Drama"),rawReleaseDate="2024-04-17"),"Cinemana"),
        AlwanSearchResult(MetaPreview(id="a",type="series",name="A",imdbRating="8.6",genres=listOf("Drama"),rawReleaseDate="2024-04-17"),"Stremio"),
        AlwanSearchResult(MetaPreview(id="b",type="movie",name="B",imdbRating="6.2",genres=listOf("Comedy"),releaseInfo="2019"),"Stremio"),
        AlwanSearchResult(MetaPreview(id="c",type="series",name="C",genres=listOf("Drama")),"Cinemana"),
    )
    @Test fun filtersProviderBeforeDeduplication() {
        val result=filterAlwanSearchResults(data,AlwanSearchFilterState(provider="Stremio"))
        assertEquals(listOf("a", "b"),result.map { it.preview.id })
        assertTrue(result.all { it.provider == "Stremio" })
    }
    @Test fun ratingAndReleaseYearExcludeUnknownMetadata() {
        val state=AlwanSearchFilterState(type="series",genre="Drama",minRating="8.0",fromYear="2023",toYear="2025")
        assertEquals(listOf("a"),filterAlwanSearchResults(data,state).map { it.preview.id })
    }
    @Test fun sortIsStableAndNoInventedRating() {
        val sorted=filterAlwanSearchResults(data,AlwanSearchFilterState(sort="rating"))
        assertEquals(listOf("a", "b", "c"),sorted.map { it.preview.id })
    }
    @Test fun resetPreservesSelectedContentType() {
        val filtered=AlwanSearchFilterState(type="movie",provider="Stremio",genre="Drama",sort="rating")
        assertFalse(filtered.reset().hasActiveFilters())
        assertEquals("movie",filtered.reset().type)
    }
}
