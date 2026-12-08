package com.nuvio.app.features.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nuvio.app.features.search.AlwanSearchResult
import com.nuvio.app.features.search.rating
import com.nuvio.app.features.search.releaseYear
import com.nuvio.app.features.search.rememberResultPosterModel
import com.nuvio.app.core.ui.NuvioBackButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioNetworkOfflineCard
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.PosterMetadataRow
import com.nuvio.app.core.ui.SkeletonPoster
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.components.PosterGridTile
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.navigation.LocalUseNativeNavigation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CatalogScreen(
    title: String,
    subtitle: String,
    target: CatalogTarget,
    onBack: () -> Unit,
    repository: CatalogSession,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var headerHeightPx by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CatalogGrid(
            target = target,
            repository = repository,
            onPosterClick = onPosterClick,
            onPosterLongClick = onPosterLongClick,
            topPadding = with(LocalDensity.current) { headerHeightPx.toDp() },
        )
        CatalogHeader(
            title = title,
            subtitle = subtitle,
            modifier = Modifier.onSizeChanged { headerHeightPx = it.height },
            onBack = onBack,
        )
    }
}

@Composable
internal fun CatalogGrid(
    target: CatalogTarget,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
    repository: CatalogSession,
    topPadding: Dp = 0.dp,
    alwaysShowImdbRating: Boolean = false,
) {
    val uiState by repository.uiState.collectAsStateWithLifecycle()
    val homeCatalogSettingsUiState by HomeCatalogSettingsRepository.uiState.collectAsStateWithLifecycle()
    val posterCardStyle = rememberPosterCardStyleUiState()
    val networkStatusUiState by NetworkStatusRepository.uiState.collectAsStateWithLifecycle()
    val watchedUiState by remember {
        WatchedRepository.ensureLoaded()
        WatchedRepository.uiState
    }.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val initialScrollPosition = remember(
        target,
        homeCatalogSettingsUiState.hideUnreleasedContent,
    ) {
        repository.scrollPosition(
            target = target,
        )
    }
    val gridState = key(target) {
        rememberLazyGridState(
            initialFirstVisibleItemIndex = initialScrollPosition.firstVisibleItemIndex,
            initialFirstVisibleItemScrollOffset = initialScrollPosition.firstVisibleItemScrollOffset,
        )
    }
    var observedOfflineState by remember { mutableStateOf(false) }

    LaunchedEffect(target, homeCatalogSettingsUiState.hideUnreleasedContent) {
        repository.load(
            target = target,
        )
    }

    LaunchedEffect(gridState, target, homeCatalogSettingsUiState.hideUnreleasedContent) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                repository.saveScrollPosition(
                    target = target,
                    firstVisibleItemIndex = index,
                    firstVisibleItemScrollOffset = offset,
                )
            }
    }

    LaunchedEffect(gridState, uiState.canLoadMore, uiState.isLoading) {
        snapshotFlow { gridState.layoutInfo }
            .map { layoutInfo ->
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layoutInfo.totalItemsCount - 6
            }
            .distinctUntilChanged()
            .filter { it && uiState.canLoadMore && !uiState.isLoading }
            .collect {
                repository.loadMore()
            }
    }

    LaunchedEffect(networkStatusUiState.condition, target) {
        when (networkStatusUiState.condition) {
            NetworkCondition.NoInternet,
            NetworkCondition.ServersUnreachable,
            -> {
                observedOfflineState = true
            }

            NetworkCondition.Online -> {
                if (!observedOfflineState) return@LaunchedEffect
                observedOfflineState = false
                repository.load(
                    target = target,
                    force = true,
                )
            }

            NetworkCondition.Unknown,
            NetworkCondition.Checking,
            -> Unit
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val isFilmography = (target as? CatalogTarget.CinemanaSnapshot)?.filmography == true
        val columns = if (isFilmography) 1 else remember(maxWidth) { catalogGridColumnsForWidth(maxWidth) }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = topPadding + 12.dp,
                end = 16.dp,
                bottom = nuvioSafeBottomPadding(28.dp),
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (uiState.items.isEmpty() && uiState.isLoading) {
                items(columns * 3) {
                    SkeletonPoster(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = posterCardStyle.cornerRadiusDp.dp,
                        showLabels = !posterCardStyle.hideLabelsEnabled,
                    )
                }
            } else if (uiState.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    CatalogEmptyState(
                        errorMessage = uiState.errorMessage,
                        networkCondition = networkStatusUiState.condition,
                        onRetry = {
                            NetworkStatusRepository.requestRefresh(force = true)
                            repository.load(target = target, force = true)
                        },
                    )
                }
            } else {
                items(
                    items = uiState.items.withDuplicateSafeLazyKeys { item -> item.stableKey() },
                    key = { item -> item.lazyKey },
                ) { keyedItem ->
                    val item = keyedItem.value
                    if (isFilmography) {
                        FilmographyCard(
                            item = item,
                            posterStyle = posterCardStyle,
                            onClick = { onPosterClick?.invoke(item) },
                            onLongClick = onPosterLongClick?.let { { it(item) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        PosterGridTile(
                            item = item,
                            cornerRadiusDp = posterCardStyle.cornerRadiusDp,
                            hideLabels = posterCardStyle.hideLabelsEnabled,
                            showImdbRating = alwaysShowImdbRating || posterCardStyle.showImdbRating,
                            isWatched = WatchingState.isPosterWatched(
                                watchedKeys = watchedUiState.watchedKeys,
                                item = item,
                                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                            ),
                            onClick = onPosterClick?.let { { it(item) } },
                            onLongClick = onPosterLongClick?.let { { it(item) } },
                        )
                    }
                }
                if (uiState.isLoading) item(span = { GridItemSpan(maxLineSpan) }) {
                    CatalogLoadingFooter()
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FilmographyCard(
    item: MetaPreview,
    posterStyle: PosterCardStyleUiState,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(posterStyle.cornerRadiusDp.coerceIn(0, 40).dp)
    val width = posterStyle.widthDp.coerceIn(104, 140)
    val imageModel = rememberResultPosterModel(item.poster, item.rawPosterUrl)
    val row = AlwanSearchResult(item, provider = "")
    val year = row.releaseYear()?.toString() ?: item.releaseInfo.orEmpty()
    val genres = item.genres.take(2).joinToString(" • ")
    Row(
        modifier = modifier.height(maxOf(136, width * 4 / 3).dp)
            .clip(shape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(width.dp).fillMaxHeight().padding(horizontal = 8.dp, vertical = 9.dp).clip(shape),
            contentAlignment = Alignment.Center,
        ) {
            if (imageModel != null) {
                AsyncImage(imageModel, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    item.name.take(36), modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.nuvio.colors.textPrimary, maxLines = 3,
                )
            }
        }
        Column(
            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                item.name, modifier = Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (posterStyle.showImdbRating) PosterMetadataRow(year, item.imdbRating, style = MaterialTheme.typography.bodySmall)
            val metadata = if (posterStyle.showImdbRating) genres else listOf(year, genres).filter(String::isNotBlank).joinToString(" • ")
            if (metadata.isNotBlank()) Text(
                metadata, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!posterStyle.showImdbRating && row.rating() != null) Text(
                "IMDb ${item.imdbRating}", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.nuvio.colors.textPrimary,
            )
        }
    }
}

@Composable
internal fun CatalogHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    if (LocalUseNativeNavigation.current) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Spacer(Modifier.height(44.dp))
            content?.let { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { it() } }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
            .padding(top = 52.dp, bottom = 12.dp),
    ) {
        NuvioBackButton(
            onClick = onBack,
            modifier = Modifier
                .size(40.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            iconSize = 24.dp,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (content != null) {
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun CatalogEmptyState(
    errorMessage: String?,
    networkCondition: NetworkCondition,
    onRetry: (() -> Unit)? = null,
) {
    if (
        !errorMessage.isNullOrBlank() &&
        (networkCondition == NetworkCondition.NoInternet || networkCondition == NetworkCondition.ServersUnreachable)
    ) {
        NuvioNetworkOfflineCard(
            condition = networkCondition,
            onRetry = onRetry,
        )
        return
    }

    val loadFailed = !errorMessage.isNullOrBlank()
    HomeEmptyStateCard(
        title = stringResource(
            if (loadFailed) Res.string.catalog_load_failed_title else Res.string.catalog_empty_title,
        ),
        message = errorMessage ?: stringResource(Res.string.catalog_empty_message),
        actionLabel = if (loadFailed) stringResource(Res.string.action_retry) else null,
        onActionClick = if (loadFailed) onRetry else null,
    )
}

@Composable
private fun CatalogLoadingFooter() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        NuvioLoadingIndicator(
            modifier = Modifier.size(22.dp),
        )
    }
}

private fun catalogGridColumnsForWidth(screenWidth: Dp): Int =
    when {
        screenWidth >= 1400.dp -> 7
        screenWidth >= 1200.dp -> 6
        screenWidth >= 1000.dp -> 5
        screenWidth >= 840.dp -> 4
        else -> 3
    }
