package com.nuvio.app.features.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioNetworkOfflineCard
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioStatusModal
import androidx.compose.material3.TextButton
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioPlatformExtraTopPadding
import com.nuvio.app.core.ui.nuvioConsumePointerEvents
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.firstEnabledManifestError
import com.nuvio.app.features.addons.hasPendingEnabledManifests
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.home.buildAddonCatalogRefreshSignature
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.components.homeSectionHorizontalPaddingForWidth
import com.nuvio.app.features.home.components.HomeSkeletonRow
import com.nuvio.app.features.home.components.posterGridColumnCountForWidth
import com.nuvio.app.features.watched.WatchedRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.home_empty_no_sources_title
import nuvio.composeapp.generated.resources.search_empty_no_sources_message
import nuvio.composeapp.generated.resources.compose_search_clear
import nuvio.composeapp.generated.resources.compose_search_discover_title
import nuvio.composeapp.generated.resources.compose_search_empty_failed_message
import nuvio.composeapp.generated.resources.compose_search_empty_failed_title
import nuvio.composeapp.generated.resources.compose_search_empty_no_results_message
import nuvio.composeapp.generated.resources.compose_search_empty_no_results_title
import nuvio.composeapp.generated.resources.compose_search_empty_no_search_catalogs_message
import nuvio.composeapp.generated.resources.compose_search_empty_no_search_catalogs_title
import nuvio.composeapp.generated.resources.compose_search_placeholder
import nuvio.composeapp.generated.resources.compose_search_recent_searches
import nuvio.composeapp.generated.resources.compose_search_remove_recent_search
import nuvio.composeapp.generated.resources.cn_search_history_empty
import nuvio.composeapp.generated.resources.cn_search_opened_titles
import nuvio.composeapp.generated.resources.cn_search_opened_titles_empty
import nuvio.composeapp.generated.resources.cn_search_clear_queries
import nuvio.composeapp.generated.resources.cn_search_clear_titles
import nuvio.composeapp.generated.resources.cn_search_clear_confirm
import nuvio.composeapp.generated.resources.action_yes
import nuvio.composeapp.generated.resources.action_no
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
    onOpenedTitleLongClick: ((MetaPreview) -> Unit)? = null,
    searchTabReselectCount: Int = 0,
    scrollToTopRequests: Flow<Unit> = emptyFlow(),
) {
    val settings by remember {
        AlwanSearchSettings.ensureLoaded()
        AlwanSearchSettings.settings
    }.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val screenActive = LocalScreenActive.current
    val scope = rememberCoroutineScope()
    var isSearchFocused by remember { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var clearHistory by rememberSaveable { mutableStateOf<String?>(null) }
    var handledReselectCount by rememberSaveable { mutableStateOf(searchTabReselectCount) }
    var query by rememberSaveable { mutableStateOf("") }
    var replayCount by rememberSaveable { mutableStateOf(0) }
    var lastRecordedQuery by rememberSaveable { mutableStateOf<String?>(null) }

    fun clearSearch() {
        keyboard?.hide()
        focusManager.clearFocus()
        query = ""
        lastRecordedQuery = null
        SearchRepository.clear()
        scope.launch { listState.scrollToItem(0) }
    }

    PlatformBackHandler(enabled = screenActive && query.isNotBlank()) { clearSearch() }

    ScreenActivityEffect(listState) { screenActive ->
        if (!screenActive) {
            isSearchFocused = false
            listState.stopScroll()
        }
    }

    ScreenActivityEffect(searchTabReselectCount) { active ->
        if (!active || searchTabReselectCount == handledReselectCount) return@ScreenActivityEffect
        handledReselectCount = searchTabReselectCount
        if (query.isNotBlank()) {
            clearSearch()
        } else {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    LaunchedEffect(Unit) {
        AddonRepository.initialize()
        WatchedRepository.ensureLoaded()
        SearchHistoryRepository.ensureLoaded()
    }

    val addonsUiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val uiState by SearchRepository.uiState.collectAsStateWithLifecycle()
    val discoverUiState by SearchRepository.discoverUiState.collectAsStateWithLifecycle()
    val homeCatalogSettingsUiState by remember {
        HomeCatalogSettingsRepository.snapshot()
        HomeCatalogSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val recentSearches by SearchHistoryRepository.uiState.collectAsStateWithLifecycle()
    val openedTitles by SearchHistoryRepository.openedTitles.collectAsStateWithLifecycle()
    val watchedUiState by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val networkStatusUiState by NetworkStatusRepository.uiState.collectAsStateWithLifecycle()
    var observedOfflineState by remember { mutableStateOf(false) }
    val normalizedQuery = query.trim()
    val (resultPager, resultLists) = key(normalizedQuery.lowercase(), replayCount) {
        rememberPagerState { 3 } to List(3) { rememberLazyListState() }
    }
    val horizontalResults = key(normalizedQuery.lowercase(), replayCount) { rememberLazyListState() }
    val visibleList = if (normalizedQuery.isBlank()) listState else horizontalResults
    val requestMatches = uiState.query.equals(normalizedQuery, ignoreCase = true)
    val showVerticalResults = settings.enabled && normalizedQuery.isNotEmpty() && requestMatches && uiState.sections.isNotEmpty()
    val discoverInFocus by remember(query, listState, settings.useDiscover) {
        derivedStateOf {
            settings.useDiscover && query.isBlank() && listState.firstVisibleItemIndex > 0
        }
    }
    val openResult: ((MetaPreview) -> Unit)? = onPosterClick?.let { open ->
        { item ->
            focusManager.clearFocus()
            SearchHistoryRepository.recordOpenedTitle(item)
            SearchHistoryRepository.recordSearch(normalizedQuery)
            open(item)
        }
    }

    ScreenActivityEffect(scrollToTopRequests, showVerticalResults, visibleList) { screenActive ->
        if (!screenActive || showVerticalResults) return@ScreenActivityEffect
        scrollToTopRequests.collect {
            visibleList.animateScrollToItem(0)
        }
    }

    val addonRefreshKey = remember(addonsUiState.addons) {
        buildAddonCatalogRefreshSignature(addonsUiState.addons)
    }
    val addonManifestsLoading = addonsUiState.addons.hasPendingEnabledManifests()

    ScreenActivityEffect(addonRefreshKey, homeCatalogSettingsUiState.hideUnreleasedContent, settings.useDiscover) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        if (settings.useDiscover) SearchRepository.refreshDiscover(addonsUiState.addons)
        else SearchRepository.pauseDiscover()
    }

    ScreenActivityEffect(query, addonRefreshKey, homeCatalogSettingsUiState.hideUnreleasedContent) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) {
            lastRecordedQuery = null
            SearchRepository.clear()
        } else {
            delay(350)
            SearchRepository.search(
                query = normalizedQuery,
                addons = addonsUiState.addons,
            )
        }
    }

    ScreenActivityEffect(listState, query, discoverUiState.canLoadMore, discoverUiState.isLoading, settings.useDiscover) { screenActive ->
        if (!screenActive || query.isNotBlank() || !settings.useDiscover) return@ScreenActivityEffect

        snapshotFlow { listState.layoutInfo }
            .map { layoutInfo ->
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layoutInfo.totalItemsCount - 4
            }
            .distinctUntilChanged()
            .filter { it && discoverUiState.canLoadMore && !discoverUiState.isLoading }
            .collect {
                SearchRepository.loadMoreDiscover()
            }
    }

    ScreenActivityEffect(normalizedQuery, uiState) { screenActive ->
        if (screenActive && requestMatches && normalizedQuery != lastRecordedQuery && !uiState.isLoading &&
            (uiState.sections.isNotEmpty() || uiState.emptyStateReason == SearchEmptyStateReason.NoResults)
        ) {
            lastRecordedQuery = normalizedQuery
            SearchHistoryRepository.recordSearch(normalizedQuery)
        }
    }

    ScreenActivityEffect(networkStatusUiState.condition, query, addonRefreshKey, settings.useDiscover) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        when (networkStatusUiState.condition) {
            NetworkCondition.NoInternet,
            NetworkCondition.ServersUnreachable,
            -> {
                observedOfflineState = true
            }

            NetworkCondition.Online -> {
                if (!observedOfflineState) return@ScreenActivityEffect
                observedOfflineState = false

                val normalizedQuery = query.trim()
                if (normalizedQuery.isBlank() && settings.useDiscover) {
                    SearchRepository.refreshDiscover(
                        addons = addonsUiState.addons,
                        forceRefresh = true,
                    )
                } else if (normalizedQuery.isNotBlank()) {
                    SearchRepository.search(
                        query = normalizedQuery,
                        addons = addonsUiState.addons,
                        forceRefresh = true,
                    )
                }
            }

            NetworkCondition.Unknown,
            NetworkCondition.Checking,
            -> Unit
        }
    }

    if (historyOpen && settings.useHistoryButton) {
        NuvioModalBottomSheet(
            onDismissRequest = { historyOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column {
              SearchRecentSection(
                recentSearches = recentSearches,
                onSearchPress = {
                    replayCount++
                    if (it.equals(normalizedQuery, ignoreCase = true)) {
                        SearchRepository.search(it, addonsUiState.addons, forceRefresh = true)
                    }
                    query = it
                    SearchHistoryRepository.recordSearch(it)
                    historyOpen = false
                },
                onRemoveSearch = SearchHistoryRepository::removeSearch,
                showEmpty = true,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
              )
              TextButton(onClick = { clearHistory = "queries" }, enabled = recentSearches.isNotEmpty()) {
                  Text(stringResource(Res.string.cn_search_clear_queries))
              }
              TextButton(onClick = { clearHistory = "titles" }, enabled = openedTitles.isNotEmpty()) {
                  Text(stringResource(Res.string.cn_search_clear_titles))
              }
            }
        }
    }
    clearHistory?.let { target ->
        NuvioStatusModal(
            title = stringResource(if (target == "queries") Res.string.cn_search_clear_queries else Res.string.cn_search_clear_titles),
            message = stringResource(Res.string.cn_search_clear_confirm),
            isVisible = true,
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onConfirm = {
                if (target == "queries") {
                    lastRecordedQuery = normalizedQuery
                    SearchHistoryRepository.clearSearches()
                } else SearchHistoryRepository.clearOpenedTitles()
                clearHistory = null
            },
            onDismiss = { clearHistory = null },
        )
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
    ) {
        val discoverColumns = remember(maxWidth) {
            posterGridColumnCountForWidth(maxWidth)
        }
        val homeSectionPadding = remember(maxWidth) {
            homeSectionHorizontalPaddingForWidth(maxWidth.value)
        }
        val headerTitle = when {
            query.isNotBlank() -> stringResource(Res.string.compose_nav_search)
            discoverInFocus -> stringResource(Res.string.compose_search_discover_title)
            else -> stringResource(Res.string.compose_nav_search)
        }

        val header: @Composable () -> Unit = {
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.background)
                        .nuvioConsumePointerEvents(),
                )
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NuvioScreenHeader(
                        title = headerTitle,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        includeStatusBarPadding = !settings.enabled,
                    ) {
                        if (settings.useHistoryButton) IconButton(onClick = {
                            focusManager.clearFocus()
                            historyOpen = true
                        }) {
                            Icon(
                                Icons.Rounded.History,
                                stringResource(Res.string.compose_search_recent_searches),
                                tint = MaterialTheme.nuvio.colors.textPrimary,
                            )
                        }
                    }
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(6.dp))
                    androidx.compose.foundation.layout.Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        NuvioInputField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = stringResource(Res.string.compose_search_placeholder),
                            shape = RoundedCornerShape(NuvioTokens.Radius.xl),
                            modifier = Modifier
                                .focusRequester(focusRequester)
                                .onFocusChanged { isSearchFocused = it.isFocused },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                SearchHistoryRepository.recordSearch(query)
                                focusManager.clearFocus()
                            }),
                            trailingContent = if (query.isNotBlank()) {
                                {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(Res.string.compose_search_clear),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
        val searchContent: LazyListScope.() -> Unit = {
            if (query.isBlank()) {
                if (!settings.enabled && isSearchFocused && recentSearches.isNotEmpty()) {
                    item(key = "recent_searches") {
                        SearchRecentSection(
                            recentSearches = recentSearches,
                            onSearchPress = { recentQuery -> query = recentQuery },
                            onRemoveSearch = SearchHistoryRepository::removeSearch,
                        )
                    }
                }
                if (!settings.useDiscover) {
                    item(key = "opened_search_titles_header") {
                        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(Res.string.cn_search_opened_titles),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.nuvio.colors.textPrimary,
                            )
                            if (openedTitles.isEmpty()) Text(
                                stringResource(Res.string.cn_search_opened_titles_empty),
                                color = MaterialTheme.nuvio.colors.textMuted,
                            )
                        }
                    }
                    items(openedTitles, key = { "search_history:${it.stableKey()}" }) { title ->
                        VerticalSearchCard(
                            item = title,
                            settings = settings,
                            isWatched = WatchingState.isPosterWatched(
                                watchedUiState.watchedKeys, title, fullyWatchedSeriesKeys,
                            ),
                            onClick = { openResult?.invoke(title) },
                            onLongClick = onOpenedTitleLongClick?.let { action -> { action(title) } },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }
                } else {
                    discoverContent(
                        state = discoverUiState,
                        isSourceLoading = addonManifestsLoading,
                        columns = discoverColumns,
                        networkCondition = networkStatusUiState.condition,
                        onTypeSelected = SearchRepository::selectDiscoverType,
                        onCatalogSelected = SearchRepository::selectDiscoverCatalog,
                        onGenreSelected = SearchRepository::selectDiscoverGenre,
                        onRetry = {
                            NetworkStatusRepository.requestRefresh(force = true)
                            if (addonsUiState.addons.firstEnabledManifestError() != null) {
                                AddonRepository.refreshAll()
                            } else {
                                SearchRepository.refreshDiscover(
                                    addons = addonsUiState.addons,
                                    forceRefresh = true,
                                )
                            }
                        },
                        watchedKeys = watchedUiState.watchedKeys,
                        fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                        onPosterClick = onPosterClick,
                        onPosterLongClick = onPosterLongClick,
                    )
                }
            } else {
                val isWaitingForSearch = normalizedQuery.isNotBlank() && !requestMatches
                when {
                    isWaitingForSearch || ((uiState.isLoading || addonManifestsLoading) && uiState.sections.isEmpty()) -> {
                        if (settings.enabled) item {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                NuvioLoadingIndicator()
                            }
                        } else items(2) {
                            HomeSkeletonRow(horizontalPadding = homeSectionPadding)
                        }
                    }

                    uiState.sections.isEmpty() -> {
                        item {
                            SearchEmptyStateCard(
                                reason = uiState.emptyStateReason,
                                errorMessage = uiState.errorMessage,
                                networkCondition = networkStatusUiState.condition,
                                onRetry = {
                                    if (normalizedQuery.isNotBlank()) {
                                        NetworkStatusRepository.requestRefresh(force = true)
                                        if (addonsUiState.addons.firstEnabledManifestError() != null) {
                                            AddonRepository.refreshAll()
                                        } else {
                                            SearchRepository.search(
                                                query = normalizedQuery,
                                                addons = addonsUiState.addons,
                                                forceRefresh = true,
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.padding(horizontal = homeSectionPadding),
                            )
                        }
                    }

                    else -> {
                        items(
                            items = uiState.sections.withDuplicateSafeLazyKeys { section -> section.key },
                            key = { section -> section.lazyKey },
                        ) { keyedSection ->
                            val section = keyedSection.value
                            HomeCatalogRowSection(
                                section = section,
                                modifier = Modifier.padding(bottom = 12.dp),
                                watchedKeys = watchedUiState.watchedKeys,
                                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                                onPosterClick = openResult,
                                onPosterLongClick = onPosterLongClick,
                            )
                        }
                        if (uiState.isLoading) {
                            item(key = "search_loading_more") {
                                HomeSkeletonRow(
                                    horizontalPadding = homeSectionPadding,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (settings.enabled) {
            val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                MaterialTheme.nuvio.spacing.screenTop + nuvioPlatformExtraTopPadding
            Column(Modifier.fillMaxSize().padding(top = top)) {
                header()
                if (showVerticalResults) {
                    VerticalSearchResults(
                        sections = uiState.sections,
                        settings = settings,
                        isLoading = uiState.isLoading,
                        watchedKeys = watchedUiState.watchedKeys,
                        fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                        pager = resultPager,
                        pageLists = resultLists,
                        scrollToTopRequests = scrollToTopRequests,
                        onClick = openResult,
                        onLongClick = onPosterLongClick,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    NuvioScreen(
                        topPadding = 0.dp,
                        horizontalPadding = 0.dp,
                        listState = visibleList,
                        modifier = Modifier.weight(1f),
                        itemSpacing = if (settings.useDiscover) MaterialTheme.nuvio.spacing.listGap else settings.cardSpacingDp.dp,
                        content = searchContent,
                    )
                }
            }
        } else {
            NuvioScreen(horizontalPadding = 0.dp, listState = visibleList, modifier = Modifier.fillMaxSize()) {
                stickyHeader { header() }
                searchContent()
            }
        }
    }
}

@Composable
private fun SearchEmptyStateCard(
    reason: SearchEmptyStateReason?,
    errorMessage: String?,
    networkCondition: NetworkCondition,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (
        reason == SearchEmptyStateReason.RequestFailed &&
        (networkCondition == NetworkCondition.NoInternet || networkCondition == NetworkCondition.ServersUnreachable)
    ) {
        NuvioNetworkOfflineCard(
            condition = networkCondition,
            modifier = modifier,
            onRetry = onRetry,
        )
        return
    }

    val title: String
    val message: String

    when (reason) {
        SearchEmptyStateReason.NoActiveAddons -> {
            title = stringResource(Res.string.home_empty_no_sources_title)
            message = stringResource(Res.string.search_empty_no_sources_message)
        }

        SearchEmptyStateReason.NoSearchCatalogs -> {
            title = stringResource(Res.string.compose_search_empty_no_search_catalogs_title)
            message = stringResource(Res.string.compose_search_empty_no_search_catalogs_message)
        }

        SearchEmptyStateReason.RequestFailed -> {
            title = stringResource(Res.string.compose_search_empty_failed_title)
            message = errorMessage ?: stringResource(Res.string.compose_search_empty_failed_message)
        }

        SearchEmptyStateReason.NoResults, null -> {
            title = stringResource(Res.string.compose_search_empty_no_results_title)
            message = stringResource(Res.string.compose_search_empty_no_results_message)
        }
    }

    HomeEmptyStateCard(
        modifier = modifier,
        title = title,
        message = message,
        actionLabel = if (reason == SearchEmptyStateReason.RequestFailed) {
            stringResource(Res.string.action_retry)
        } else {
            null
        },
        onActionClick = if (reason == SearchEmptyStateReason.RequestFailed) onRetry else null,
    )
}

@Composable
private fun SearchRecentSection(
    recentSearches: List<String>,
    onSearchPress: (String) -> Unit,
    onRemoveSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
    showEmpty: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(Res.string.compose_search_recent_searches),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (showEmpty && recentSearches.isEmpty()) {
            Text(stringResource(Res.string.cn_search_history_empty), color = MaterialTheme.nuvio.colors.textMuted)
        }
        recentSearches.forEach { recentQuery ->
            SearchRecentRow(
                query = recentQuery,
                onSearchPress = { onSearchPress(recentQuery) },
                onRemovePress = { onRemoveSearch(recentQuery) },
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun SearchRecentRow(
    query: String,
    onSearchPress: () -> Unit,
    onRemovePress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onSearchPress)
            .padding(vertical = 2.dp)
            .background(
                color = MaterialTheme.colorScheme.background,
                shape = RoundedCornerShape(16.dp),
            )
            .padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = query,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onRemovePress) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(Res.string.compose_search_remove_recent_search),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
