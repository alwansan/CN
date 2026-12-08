package com.nuvio.app.features.search

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.library.toMetaPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object SearchHistoryRepository {
    private const val MAX_RECENT_SEARCHES = 10
    private const val MAX_OPENED_TITLES = 50

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _uiState = MutableStateFlow<List<String>>(emptyList())
    val uiState: StateFlow<List<String>> = _uiState.asStateFlow()
    private val _openedTitles = MutableStateFlow<List<MetaPreview>>(emptyList())
    val openedTitles: StateFlow<List<MetaPreview>> = _openedTitles.asStateFlow()

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private var hasLoaded = false
    private var recentSearches: List<String> = emptyList()
    private var recentTitles: List<LibraryItem> = emptyList()

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun recordOpenedTitle(title: MetaPreview) {
        ensureLoaded()
        if (!_enabled.value) return
        val entry = title.toLibraryItem(savedAtEpochMs = 0L).copy(
            posterShape = title.posterShape,
            rawPosterUrl = title.rawPosterUrl,
            landscapePoster = title.landscapePoster,
        )
        saveTitles((listOf(entry) + recentTitles.filterNot { it.id == title.id && it.type == title.type })
            .take(MAX_OPENED_TITLES))
    }

    fun removeOpenedTitle(title: MetaPreview) {
        ensureLoaded()
        saveTitles(recentTitles.filterNot { it.id == title.id && it.type == title.type })
    }

    fun clearOpenedTitles() {
        ensureLoaded()
        saveTitles(emptyList())
    }

    fun clearSearches() {
        ensureLoaded()
        if (recentSearches.isEmpty()) return
        recentSearches = emptyList()
        publish()
        persist()
    }

    private fun saveTitles(titles: List<LibraryItem>) {
        if (titles == recentTitles) return
        SearchHistoryStorage.saveOpenedTitles(json.encodeToString(titles))
        recentTitles = titles
        publish()
    }

    fun setEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_enabled.value == enabled) return
        _enabled.value = enabled
        SearchHistoryStorage.saveEnabled(enabled)
        publish()
    }

    fun recordSearch(query: String) {
        ensureLoaded()
        if (!_enabled.value) return
        val normalizedQuery = query.trim()
        if (normalizedQuery.length < 2) return

        val updatedSearches = applySearchHistoryEntry(
            current = recentSearches,
            query = normalizedQuery,
            limit = MAX_RECENT_SEARCHES,
        )
        if (updatedSearches == recentSearches) return

        recentSearches = updatedSearches
        publish()
        persist()
    }

    fun removeSearch(query: String) {
        ensureLoaded()
        val updatedSearches = recentSearches.filterNot { it == query }
        if (updatedSearches == recentSearches) return

        recentSearches = updatedSearches
        publish()
        persist()
    }

    private fun loadFromDisk() {
        hasLoaded = true
        _enabled.value = SearchHistoryStorage.loadEnabled() ?: true
        val payload = SearchHistoryStorage.loadPayload().orEmpty().trim()
        recentSearches = if (payload.isEmpty()) {
            emptyList()
        } else {
            runCatching {
                json.decodeFromString<List<String>>(payload)
            }.getOrDefault(emptyList())
                .map { it.trim() }
                .filter { it.length >= 2 }
                .distinct()
                .take(MAX_RECENT_SEARCHES)
        }
        recentTitles = SearchHistoryStorage.loadOpenedTitles()?.let { stored ->
            runCatching { json.decodeFromString<List<LibraryItem>>(stored) }.getOrDefault(emptyList())
                .distinctBy { it.type to it.id }.take(MAX_OPENED_TITLES)
        }.orEmpty()
        publish()
    }

    private fun publish() {
        _uiState.value = if (_enabled.value) recentSearches else emptyList()
        _openedTitles.value = if (_enabled.value) recentTitles.map(LibraryItem::toMetaPreview) else emptyList()
    }

    private fun persist() {
        SearchHistoryStorage.savePayload(json.encodeToString(recentSearches))
    }
}

internal fun applySearchHistoryEntry(
    current: List<String>,
    query: String,
    limit: Int,
): List<String> =
    buildList {
        add(query)
        current.forEach { existing ->
            if (existing != query && size < limit) {
                add(existing)
            }
        }
    }
