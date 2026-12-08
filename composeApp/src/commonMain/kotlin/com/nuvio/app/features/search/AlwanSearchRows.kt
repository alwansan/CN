package com.nuvio.app.features.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.nuvio.app.core.poster.CustomPosterFallbackInterceptor
import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.reapplyCustomPosterUrl
import com.nuvio.app.core.ui.*
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.posterArtwork
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.features.watching.application.WatchingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val resultTypes = listOf("all", "movie", "series")

/**
 * Vertical results use the existing Nuvio episode-list card geometry, poster-radius settings,
 * native dropdown chip/sheet components and the shared custom-poster fallback pipeline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerticalSearchResults(
    sections: List<HomeCatalogSection>,
    settings: VerticalSearchSettings,
    isLoading: Boolean,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    scrollToTopRequests: Flow<Unit>,
    onClick: ((MetaPreview) -> Unit)?,
    onLongClick: ((MetaPreview) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun tr(ar: String, en: String) = if (rtl) ar else en
    val pager = rememberPagerState { resultTypes.size }
    val scope = rememberCoroutineScope()
    var provider by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf("") }
    var minRating by rememberSaveable { mutableStateOf("") }
    var maxRating by rememberSaveable { mutableStateOf("") }
    var fromYear by rememberSaveable { mutableStateOf("") }
    var toYear by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("provider") }
    var filtersVisible by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val originalRows = remember(sections) {
        sections.flatMap { section -> section.items.map { AlwanSearchResult(it, section.addonName) } }
    }
    val providers = remember(originalRows) { originalRows.map { it.provider }.distinct().sorted() }
    val genres = remember(originalRows) { originalRows.flatMap { it.preview.genres }.distinct().sorted() }
    val years = remember(originalRows) { originalRows.mapNotNull { it.releaseYear() }.distinct().sortedDescending() }
    val state = AlwanSearchFilterState("all", provider, genre, minRating, maxRating, fromYear, toYear, sort)
    val accepted by produceState(emptyList<AlwanSearchResult>(), originalRows, state) {
        value = withContext(Dispatchers.Default) { filterAlwanSearchResults(originalRows, state) }
    }
    val grouped = remember(accepted) { accepted.groupBy { it.preview.type } }
    val titles = listOf(tr("الكل", "All"), tr("أفلام", "Movies"), tr("مسلسلات", "Series"))
    val selectPage: (Int) -> Unit = { page -> scope.launch { pager.animateScrollToPage(page) } }

    if (filtersVisible) {
        NuvioModalBottomSheet(
            sheetState = sheetState,
            onDismissRequest = { filtersVisible = false },
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(tr("فلاتر البحث", "Search filters"), style = MaterialTheme.typography.titleLarge)
                NuvioBottomSheetDivider()
                Text(tr("اختر المزود والتصنيف وحدود التقييم وسنة الإصدار.",
                    "Filter by provider, genre, rating and release year."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Reuse Nuvio's dropdown control and its native selection sheet.
                SearchFilterDropdown(tr("المزود", "Provider"), provider,
                    listOf(NuvioDropdownOption("", tr("كل المزودين", "All providers"))) +
                        providers.map { NuvioDropdownOption(it, it) }, { provider = it }, rtl)
                SearchFilterDropdown(tr("التصنيف", "Genre"), genre,
                    listOf(NuvioDropdownOption("", tr("جميع التصنيفات", "All genres"))) +
                        genres.map { NuvioDropdownOption(it, it) }, { genre = it }, rtl)
                val ratings = listOf(NuvioDropdownOption("", tr("الكل", "Any"))) +
                    (0..20).map { NuvioDropdownOption((it / 2.0).toString(), "IMDb ${it / 2.0}+") }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        SearchFilterDropdown(tr("أقل تقييم IMDb", "Min IMDb"), minRating,
                            ratings, { minRating = it }, rtl)
                    }
                    Box(Modifier.weight(1f)) {
                        SearchFilterDropdown(tr("أعلى تقييم IMDb", "Max IMDb"), maxRating,
                            ratings.map { it.copy(label = it.label.removeSuffix("+")) }, { maxRating = it }, rtl)
                    }
                }
                val yearOptions = listOf(NuvioDropdownOption("", tr("كل السنوات", "Any year"))) +
                    years.map { NuvioDropdownOption(it.toString(), it.toString()) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        SearchFilterDropdown(tr("من سنة", "From year"), fromYear,
                            yearOptions, { fromYear = it }, rtl)
                    }
                    Box(Modifier.weight(1f)) {
                        SearchFilterDropdown(tr("إلى سنة", "To year"), toYear,
                            yearOptions, { toYear = it }, rtl)
                    }
                }
                val sortOptions = listOf(
                    NuvioDropdownOption("provider", tr("ترتيب المزود", "Provider order")),
                    NuvioDropdownOption("rating", tr("الأعلى تقييماً", "Top rated")),
                    NuvioDropdownOption("latest", tr("الأحدث إصداراً", "Newest release")),
                    NuvioDropdownOption("oldest", tr("الأقدم إصداراً", "Oldest release")),
                    NuvioDropdownOption("popular", tr("الأكثر شعبية", "Most popular")),
                    NuvioDropdownOption("title", tr("حسب العنوان", "Title A–Z")),
                )
                SearchFilterDropdown(tr("الترتيب", "Sort by"), sort, sortOptions, { sort = it }, rtl)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = {
                        provider = ""; genre = ""; minRating = ""; maxRating = ""
                        fromYear = ""; toYear = ""; sort = "provider"
                    }) { Text(tr("إعادة ضبط", "Reset")) }
                    NuvioPrimaryButton(
                        text = tr("عرض ${accepted.size} نتيجة", "Show ${accepted.size} results"),
                        onClick = { filtersVisible = false },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val filter: @Composable () -> Unit = {
                SearchFilterIcon(state.hasActiveFilters(), { filtersVisible = true }, tr("فلاتر البحث", "Search filters"))
            }
            if (!rtl) filter()
            SearchTypeTabs(titles, pager, selectPage, Modifier.weight(1f))
            if (rtl) filter()
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
            val listState = rememberLazyListState()
            ScreenActivityEffect(scrollToTopRequests, page, pager.settledPage) { active ->
                if (active && page == pager.settledPage) scrollToTopRequests.collect { listState.animateScrollToItem(0) }
            }
            val groups = when (page) {
                0 -> listOf(2, 1)
                else -> listOf(page)
            }
            NuvioScreen(topPadding = 8.dp, horizontalPadding = 16.dp, listState = listState) {
                groups.forEach { index ->
                    val group = resultTypes[index]
                    val rows = grouped[group].orEmpty()
                    if (rows.isNotEmpty()) {
                        item(key = "search_header_$group") {
                            Text(
                                titles[index],
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.nuvio.colors.textPrimary,
                            )
                        }
                        items(if (page == 0) rows.take(5) else rows, key = { "${it.preview.type}:${it.preview.id}" }) { row ->
                            NuvioSearchEpisodeStyleCard(
                                row = row,
                                settings = settings,
                                isWatched = WatchingState.isPosterWatched(watchedKeys, row.preview, fullyWatchedSeriesKeys),
                                onClick = { onClick?.invoke(row.preview) },
                                onLongClick = onLongClick?.let { callback -> { callback(row.preview) } },
                                modifier = Modifier.fillMaxWidth().padding(vertical = (settings.cardSpacingDp.coerceIn(4, 18) / 2f).dp),
                            )
                        }
                        if (page == 0 && rows.size > 5) item(key = "search_more_$group") {
                            TextButton(onClick = { selectPage(index) }, modifier = Modifier.fillMaxWidth()) {
                                Text(tr("عرض الكل (${rows.size})", "Show all (${rows.size})"))
                            }
                        }
                    }
                }
                if (isLoading) item(key = "search_loading") {
                    NuvioLoadingIndicator(Modifier.padding(12.dp))
                }
                if (!isLoading && groups.all { grouped[resultTypes[it]].isNullOrEmpty() }) item(key = "search_no_matches") {
                    Text(
                        tr("لا توجد نتائج مطابقة. عدّل الفلاتر أو أعد ضبطها.",
                            "No matching results. Adjust or reset your filters."),
                        modifier = Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.nuvio.colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchTypeTabs(
    labels: List<String>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.md)
    val gap = 6.dp
    BoxWithConstraints(modifier.selectableGroup()) {
        val width = (maxWidth - gap * (labels.size - 1)) / labels.size
        Box(
            Modifier.offset {
                val page = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, labels.lastIndex.toFloat())
                IntOffset(((width + gap).toPx() * page).roundToInt(), 0)
            }.width(width).height(44.dp)
                .background(tokens.colors.overlaySelected, shape),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            labels.forEachIndexed { index, label ->
                SearchTypeChip(label, pager.currentPage == index, { onSelect(index) }, Modifier.weight(1f).height(44.dp))
            }
        }
    }
}

@Composable
private fun SearchTypeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val contentColor by animateColorAsState(if (selected) tokens.colors.textPrimary else tokens.colors.textMuted)
    val borderColor by animateColorAsState(if (selected) tokens.colors.borderSelected else tokens.colors.borderStrong)
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.semantics { role = Role.Tab },
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = Color.Transparent,
        contentColor = contentColor,
        border = BorderStroke(tokens.borders.thin, borderColor),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8,
                    vertical = tokens.components.chipVerticalPadding),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchFilterIcon(
    active: Boolean,
    onClick: () -> Unit,
    description: String,
) {
    val tokens = MaterialTheme.nuvio
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        BadgedBox(badge = {
            if (active) Badge(containerColor = tokens.colors.accent)
        }) {
            Icon(
                imageVector = Icons.Rounded.FilterList,
                contentDescription = description,
                tint = tokens.colors.textPrimary,
            )
        }
    }
}

@Composable
private fun SearchFilterDropdown(
    title: String,
    value: String,
    options: List<NuvioDropdownOption>,
    onValue: (String) -> Unit,
    rtl: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        NuvioDropdownChip(
            title = title,
            label = options.firstOrNull { it.key == value }?.label ?: if (rtl) "الكل" else "All",
            selectedKey = value,
            options = options,
            onSelected = { onValue(it.key) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun NuvioSearchEpisodeStyleCard(
    row: AlwanSearchResult,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    useSearchPosterSettings: Boolean = true,
    settings: VerticalSearchSettings = VerticalSearchSettings(),
    isWatched: Boolean = false,
) {
    val item = if (useSearchPosterSettings) {
        CustomPosterUrlRepository.ensureLoaded()
        val pattern by CustomPosterUrlRepository.pattern.collectAsStateWithLifecycle()
        val enabledScreens by CustomPosterUrlRepository.enabledScreens.collectAsStateWithLifecycle()
        val actualPattern = if (CustomPosterScreen.SEARCH in enabledScreens) pattern else ""
        remember(row.preview, actualPattern) { row.preview.reapplyCustomPosterUrl(actualPattern) }
    } else row.preview
    val posterStyle = rememberPosterCardStyleUiState()
    val artwork = item.posterArtwork(posterStyle)
    val context = LocalPlatformContext.current
    val imageModel = remember(artwork, context) {
        if (!artwork.imageUrl.isNullOrBlank() && !artwork.fallbackUrl.isNullOrBlank() &&
            artwork.imageUrl != artwork.fallbackUrl
        ) {
            ImageRequest.Builder(context)
                .data(artwork.imageUrl)
                .memoryCacheKeyExtras(mapOf(CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to artwork.fallbackUrl))
                .build()
        } else artwork.imageUrl
    }
    val tokens = MaterialTheme.nuvio
    val cardShape = RoundedCornerShape((settings.cardRadiusDp ?: posterStyle.cornerRadiusDp).coerceIn(0, 40).dp)
    val posterRadius = posterStyle.cornerRadiusDp.coerceIn(0, 40).dp
    val posterShape = RoundedCornerShape(posterRadius)
    val metadataStyle = MaterialTheme.typography.bodySmall.scaled(settings.metadataFontPercent)
    BoxWithConstraints(
        modifier = modifier
            .clip(cardShape)
            .background(tokens.colors.surfaceCard)
            .border(tokens.borders.thin, tokens.colors.borderDefault, cardShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
    ) {
        val posterWidth = artwork.shape.cardWidth(posterStyle.widthDp).coerceAtMost(maxWidth * 0.45f)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.width(posterWidth).aspectRatio(artwork.shape.aspectRatio)
                    .clip(posterShape)
                    .background(tokens.colors.surface)
                    .nuvioCardDepth(shape = posterShape, surface = NuvioCardDepthSurface.Posters)
                    .posterCardClickable(onClick, onLongClick, artwork.imageUrl, posterRadius),
                contentAlignment = Alignment.Center,
            ) {
                if (imageModel != null) {
                    AsyncImage(imageModel, item.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                } else {
                    Text(
                        item.name, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted,
                        modifier = Modifier.padding(4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (artwork.showLandscapeOverlay && !item.logo.isNullOrBlank()) AsyncImage(
                    item.logo, null,
                    Modifier.align(Alignment.BottomStart).fillMaxWidth(0.65f).height(28.dp).padding(4.dp),
                    contentScale = ContentScale.Fit,
                )
                NuvioPosterWatchedOverlay(isWatched = isWatched)
            }
            Column(
                Modifier.weight(1f).padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (!posterStyle.hideLabelsEnabled) Text(
                    item.name,
                    style = MaterialTheme.typography.titleMedium.scaled(settings.titleFontPercent),
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                PosterMetadataRow(
                    detailLine = item.releaseInfo?.takeIf { settings.showReleaseDate && !posterStyle.hideLabelsEnabled }
                        ?.let { formatReleaseDateForDisplay(it) },
                    imdbRating = item.imdbRating.takeIf { settings.showImdb },
                    style = metadataStyle,
                )
                if (settings.showGenres && !posterStyle.hideLabelsEnabled && item.genres.isNotEmpty()) Text(
                    item.genres.take(2).joinToString(" • "), style = metadataStyle,
                    color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun TextStyle.scaled(percent: Int): TextStyle {
    val scale = percent.coerceIn(75, 150) / 100f
    return copy(
        fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
    )
}
