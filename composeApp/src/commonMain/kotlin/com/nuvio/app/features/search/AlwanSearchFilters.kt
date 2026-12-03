package com.nuvio.app.features.search

import com.nuvio.app.features.home.MetaPreview

/** Filters only metadata that a provider actually supplies; unknown values are not fabricated. */
internal data class AlwanSearchFilterState(
    val type: String = "all",
    val provider: String = "",
    val genre: String = "",
    val minRating: String = "",
    val maxRating: String = "",
    val fromYear: String = "",
    val toYear: String = "",
    val sort: String = "provider",
) {
    fun hasActiveFilters(): Boolean = provider.isNotEmpty() || genre.isNotEmpty() ||
        minRating.isNotEmpty() || maxRating.isNotEmpty() ||
        fromYear.isNotEmpty() || toYear.isNotEmpty() || sort != "provider"
    fun reset(): AlwanSearchFilterState = copy(
        provider = "", genre = "", minRating = "", maxRating = "",
        fromYear = "", toYear = "", sort = "provider",
    )
}

internal data class AlwanSearchResult(val preview: MetaPreview, val provider: String)

internal fun AlwanSearchResult.releaseYear(): Int? =
    Regex("(?:19|20|21)\\d{2}").find(preview.rawReleaseDate.orEmpty())?.value?.toIntOrNull()
        ?: Regex("(?:19|20|21)\\d{2}").find(preview.releaseInfo.orEmpty())?.value?.toIntOrNull()

internal fun AlwanSearchResult.rating(): Double? = preview.imdbRating?.toDoubleOrNull()

internal fun filterAlwanSearchResults(
    rows: List<AlwanSearchResult>, state: AlwanSearchFilterState,
): List<AlwanSearchResult> {
    val matches = rows.filter { row ->
        val meta = row.preview
        val year = row.releaseYear()
        val rating = row.rating()
        (state.type == "all" || meta.type == state.type) &&
            (state.provider.isEmpty() || row.provider == state.provider) &&
            (state.genre.isEmpty() || meta.genres.any { it.equals(state.genre, ignoreCase = true) }) &&
            (state.minRating.isEmpty() || (rating != null && rating >= state.minRating.toDouble())) &&
            (state.maxRating.isEmpty() || (rating != null && rating <= state.maxRating.toDouble())) &&
            (state.fromYear.isEmpty() || (year != null && year >= state.fromYear.toInt())) &&
            (state.toYear.isEmpty() || (year != null && year <= state.toYear.toInt()))
    }.distinctBy { "${it.preview.type}:${it.preview.id}" }
    // Stable sort: equal scores retain the provider's original order.
    return when (state.sort) {
        "rating" -> matches.sortedWith(compareByDescending<AlwanSearchResult> { it.rating() ?: -1.0 })
        "latest" -> matches.sortedWith(compareByDescending<AlwanSearchResult> { it.releaseYear() ?: -1 })
        "oldest" -> matches.sortedWith(compareBy<AlwanSearchResult> { it.releaseYear() ?: Int.MAX_VALUE })
        "popular" -> matches.sortedWith(compareByDescending<AlwanSearchResult> { it.preview.popularity ?: -1.0 })
        "title" -> matches.sortedBy { it.preview.name.lowercase() }
        else -> matches
    }
}
