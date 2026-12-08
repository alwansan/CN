package com.nuvio.app.features.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalDensity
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerticalSearchResults(
    sections: List<HomeCatalogSection>,
    settings: VerticalSearchSettings,
    isLoading: Boolean,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    pager: PagerState,
    pageLists: List<LazyListState>,
    scrollToTopRequests: Flow<Unit>,
    onClick: ((MetaPreview) -> Unit)?,
    onLongClick: ((MetaPreview) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun tr(ar: String, en: String) = if (rtl) ar else en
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
    val filtered by produceState<List<AlwanSearchResult>?>(null, originalRows, state) {
        value = withContext(Dispatchers.Default) { filterAlwanSearchResults(originalRows, state) }
    }
    val accepted = filtered.orEmpty()
    val grouped = remember(accepted) { accepted.groupBy { it.preview.type } }
    val titles = listOf(tr("الكل", "All"), tr("أفلام", "Movies"), tr("مسلسلات", "Series"))
    val selectPage: (Int) -> Unit = { page -> scope.launch { pager.animateScrollToPage(page) } }

    if (filtersVisible) {
        NuvioModalBottomSheet(
            sheetState = sheetState,
            onDismissRequest = { filtersVisible = false },
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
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
            val listState = pageLists[page]
            ScreenActivityEffect(scrollToTopRequests, page, pager.settledPage) { active ->
                if (active && page == pager.settledPage) scrollToTopRequests.collect { listState.animateScrollToItem(0) }
            }
            val groups = when (page) {
                0 -> listOf(2, 1)
                else -> listOf(page)
            }
            if (filtered == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { NuvioLoadingIndicator() }
                return@HorizontalPager
            }
            NuvioScreen(
                topPadding = 8.dp,
                horizontalPadding = 16.dp,
                listState = listState,
                itemSpacing = settings.cardSpacingDp.dp,
            ) {
                groups.forEach { index ->
                    val group = resultTypes[index]
                    val rows = grouped[group].orEmpty()
                    if (rows.isNotEmpty()) {
                        item(key = "search_header_$group") {
                            Text(
                                titles[index],
                                modifier = Modifier.padding(vertical = 6.dp),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.nuvio.colors.textPrimary,
                            )
                        }
                        items(if (page == 0) rows.take(5) else rows, key = { "${it.preview.type}:${it.preview.id}" }) { row ->
                            VerticalSearchCard(
                                item = row.preview,
                                settings = settings,
                                isWatched = WatchingState.isPosterWatched(watchedKeys, row.preview, fullyWatchedSeriesKeys),
                                onClick = { onClick?.invoke(row.preview) },
                                onLongClick = onLongClick?.let { callback -> { callback(row.preview) } },
                                modifier = Modifier.fillMaxWidth(),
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
internal fun VerticalSearchCard(
    item: MetaPreview,
    settings: VerticalSearchSettings,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isWatched: Boolean = false,
) {
    CustomPosterUrlRepository.ensureLoaded()
    val pattern by CustomPosterUrlRepository.pattern.collectAsStateWithLifecycle()
    val enabledScreens by CustomPosterUrlRepository.enabledScreens.collectAsStateWithLifecycle()
    val actualPattern = if (CustomPosterScreen.SEARCH in enabledScreens) pattern else ""
    val displayItem = remember(item, actualPattern) { item.reapplyCustomPosterUrl(actualPattern) }
    val posterStyle = rememberPosterCardStyleUiState()
    val artwork = displayItem.posterArtwork(posterStyle)
    val imageModel = rememberResultPosterModel(artwork.imageUrl, artwork.fallbackUrl)
    val tokens = MaterialTheme.nuvio
    val cardShape = RoundedCornerShape((settings.cardRadiusDp ?: posterStyle.cornerRadiusDp).coerceIn(0, 40).dp)
    val posterRadius = posterStyle.cornerRadiusDp.coerceIn(0, 40).dp
    val posterShape = RoundedCornerShape(posterRadius)
    val cardHeight = settings.cardHeightDp.dp
    val cardInset = (cardHeight * 0.06f).coerceIn(4.dp, 12.dp)
    val textSpacing = (cardHeight * 0.035f).coerceIn(2.dp, 7.dp)
    val titleVisible = !posterStyle.hideLabelsEnabled && settings.titleFontPercent > 0
    val showMetadata = settings.metadataFontPercent > 0
    val releaseDate = item.releaseInfo?.takeIf { showMetadata && settings.showReleaseDate && !posterStyle.hideLabelsEnabled }
        ?.let { formatReleaseDateForDisplay(it) }
    val imdbRating = item.imdbRating.takeIf { showMetadata && (settings.showImdb ?: posterStyle.showImdbRating) }
    val genres = if (showMetadata && settings.showGenres && !posterStyle.hideLabelsEnabled) {
        item.genres.take(2).joinToString(" • ")
    } else ""
    val titleLines = if (settings.cardHeightDp < 100) 1 else 2
    val geometryScale = (settings.cardHeightDp / 132f).coerceIn(0.85f, 1.2f)
    val titleStyle = MaterialTheme.typography.titleMedium.scaled(settings.titleFontPercent * geometryScale / 100f)
    val metadataStyle = MaterialTheme.typography.bodySmall.scaled(settings.metadataFontPercent * geometryScale / 100f)
    BoxWithConstraints(
        modifier = modifier
            .height(cardHeight)
            .clip(cardShape)
            .background(tokens.colors.surfaceCard)
            .border(tokens.borders.thin, tokens.colors.borderDefault, cardShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(cardInset),
        contentAlignment = Alignment.CenterStart,
    ) {
        val posterWidth = minOf(
            artwork.shape.cardWidth(posterStyle.widthDp) * (maxHeight / DefaultPosterCardHeightDp.dp),
            maxHeight * artwork.shape.aspectRatio,
            maxWidth * 0.45f,
        )
        val metadataLines = listOf(releaseDate, imdbRating, genres).count { !it.isNullOrBlank() }
        val textHeight = with(LocalDensity.current) {
            val titleHeight = if (titleVisible) titleStyle.estimatedLineHeight().toDp() * titleLines else 0.dp
            titleHeight + if (metadataLines > 0) metadataStyle.estimatedLineHeight().toDp() * metadataLines else 0.dp
        }
        val fit = if (textHeight > 0.dp) {
            ((maxHeight - textSpacing * 2) / textHeight).coerceIn(0.1f, 1f)
        } else 1f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy((cardInset * 1.5f).coerceAtMost(14.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                } else if (titleVisible) {
                    Text(
                        item.name, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted,
                        modifier = Modifier.padding(4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (artwork.showLandscapeOverlay && !item.logo.isNullOrBlank()) AsyncImage(
                    item.logo, null,
                    Modifier.align(Alignment.BottomStart).fillMaxWidth(0.65f)
                        .height((posterWidth / artwork.shape.aspectRatio * 0.3f).coerceAtMost(28.dp)).padding(2.dp),
                    contentScale = ContentScale.Fit,
                )
                NuvioPosterWatchedOverlay(isWatched = isWatched)
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(textSpacing),
            ) {
                if (titleVisible) Text(
                    item.name,
                    style = titleStyle.scaled(fit),
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                )
                if (releaseDate != null || imdbRating != null) PosterMetadataRow(
                    detailLine = releaseDate,
                    imdbRating = imdbRating,
                    style = metadataStyle.scaled(fit),
                )
                if (genres.isNotEmpty()) Text(
                    genres, style = metadataStyle.scaled(fit),
                    color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun rememberResultPosterModel(imageUrl: String?, fallbackUrl: String?): Any? {
    val context = LocalPlatformContext.current
    return remember(imageUrl, fallbackUrl, context) {
        if (!imageUrl.isNullOrBlank() && !fallbackUrl.isNullOrBlank() && imageUrl != fallbackUrl) {
            ImageRequest.Builder(context)
                .data(imageUrl)
                .memoryCacheKeyExtras(mapOf(CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to fallbackUrl))
                .build()
        } else imageUrl
    }
}

private fun TextStyle.scaled(scale: Float): TextStyle = copy(
    fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
    lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
)

private fun TextStyle.estimatedLineHeight() = if (lineHeight.isSpecified) lineHeight else fontSize * 1.25f
