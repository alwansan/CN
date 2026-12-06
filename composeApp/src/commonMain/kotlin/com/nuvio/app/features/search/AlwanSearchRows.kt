package com.nuvio.app.features.search

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Vertical results use the existing Nuvio episode-list card geometry, poster-radius settings,
 * native dropdown chip/sheet components and the shared custom-poster fallback pipeline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlwanSearchRows(
    sections: List<HomeCatalogSection>,
    onClick: ((MetaPreview) -> Unit)?,
    onLongClick: ((MetaPreview) -> Unit)? = null,
): LazyListScope.() -> Unit {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun tr(ar: String, en: String) = if (rtl) ar else en
    var type by rememberSaveable { mutableStateOf("all") }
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
    val state = AlwanSearchFilterState(type, provider, genre, minRating, maxRating, fromYear, toYear, sort)
    val accepted by produceState(emptyList<AlwanSearchResult>(), originalRows, state) {
        value = withContext(Dispatchers.Default) { filterAlwanSearchResults(originalRows, state) }
    }
    val posterStyle = rememberPosterCardStyleUiState()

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

    return {
        item(key = "alwan_search_controls") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Always keep the filter control at the physical left edge.
                    // In RTL the chips come first so that All remains the right-most option.
                    if (!rtl) {
                        SearchFilterIcon(state.hasActiveFilters(), { filtersVisible = true },
                            tr("فلاتر البحث", "Search filters"))
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "all" to tr("الكل", "All"),
                            "movie" to tr("أفلام", "Movies"),
                            "series" to tr("مسلسلات", "Series"),
                        ).forEach { (key, title) ->
                            SearchTypeChip(
                                label = title,
                                selected = type == key,
                                onClick = { type = key },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (rtl) {
                        SearchFilterIcon(state.hasActiveFilters(), { filtersVisible = true },
                            tr("فلاتر البحث", "Search filters"))
                    }
                }
                if (state.hasActiveFilters()) {
                    Text(
                        tr("${accepted.size} نتيجة مطابقة", "${accepted.size} matching results"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Avoid eager rendering: only visible items are composed by NuvioScreen's LazyColumn.
        listOf("series", "movie").filter { type == "all" || type == it }.forEach { group ->
            val filtered = accepted.filter { it.preview.type == group }
            if (filtered.isNotEmpty()) {
                item(key = "alwan_search_header_$group") {
                    Text(
                        if (group == "movie") tr("أفلام", "Movies") else tr("مسلسلات", "Series"),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.nuvio.colors.textPrimary,
                    )
                }
                val visible = if (type == "all") filtered.take(5) else filtered
                items(visible, key = { "alwan_${it.preview.type}:${it.preview.id}" }) { row ->
                    NuvioSearchEpisodeStyleCard(
                        row = row,
                        cornerRadiusDp = posterStyle.cornerRadiusDp,
                        posterWidthDp = posterStyle.widthDp,
                        onClick = { onClick?.invoke(row.preview) },
                        onLongClick = onLongClick?.let { callback -> { callback(row.preview) } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                    )
                }
                if (type == "all" && filtered.size > 5) {
                    item(key = "alwan_search_more_$group") {
                        TextButton(onClick = { type = group }, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("عرض الكل (${filtered.size})", "Show all (${filtered.size})"))
                        }
                    }
                }
            }
        }
        if (accepted.isEmpty()) {
            item(key = "alwan_search_no_matches") {
                Text(
                    tr("لا توجد نتائج مطابقة. عدّل الفلاتر أو أعد ضبطها.",
                        "No matching results. Adjust or reset your filters."),
                    modifier = Modifier.padding(20.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The standard Nuvio chip palette with centered labels for equal-width search filters. */
@Composable
private fun SearchTypeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = if (selected) tokens.colors.overlaySelected else Color.Transparent,
        contentColor = tokens.colors.textPrimary,
        border = BorderStroke(tokens.borders.thin,
            if (selected) tokens.colors.borderDefault else tokens.colors.borderStrong),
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
    cornerRadiusDp: Int,
    posterWidthDp: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    useSearchPosterSettings: Boolean = true,
) {
    val item = if (useSearchPosterSettings) {
        CustomPosterUrlRepository.ensureLoaded()
        val pattern by CustomPosterUrlRepository.pattern.collectAsStateWithLifecycle()
        val enabledScreens by CustomPosterUrlRepository.enabledScreens.collectAsStateWithLifecycle()
        val actualPattern = if (CustomPosterScreen.SEARCH in enabledScreens) pattern else ""
        remember(row.preview, actualPattern) { row.preview.reapplyCustomPosterUrl(actualPattern) }
    } else row.preview
    val showPosterRating = rememberPosterCardStyleUiState().showImdbRating
    val context = LocalPlatformContext.current
    val imageModel = remember(item.poster, item.rawPosterUrl, context) {
        if (!item.poster.isNullOrBlank() && !item.rawPosterUrl.isNullOrBlank() &&
            item.poster != item.rawPosterUrl
        ) {
            ImageRequest.Builder(context)
                .data(item.poster)
                .memoryCacheKeyExtras(mapOf(CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to item.rawPosterUrl!!))
                .build()
        } else item.poster
    }
    val shape = RoundedCornerShape(cornerRadiusDp.coerceIn(0, 40).dp)
    val actualPosterWidth = posterWidthDp.coerceIn(104, 140) // Keep all six Nuvio size presets.
    // A compact search result is shorter than a 3:2 poster card, as in the native list.
    val cardHeight = maxOf(136, actualPosterWidth * 4 / 3).dp
    // Same shape, surface/background and border as DetailSeriesContent.EpisodeListCard.
    Row(
        modifier = modifier
            .height(cardHeight)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(actualPosterWidth.dp)
                .fillMaxHeight()
                .padding(horizontal = 8.dp, vertical = 9.dp)
                .clip(shape),
            contentAlignment = Alignment.Center,
        ) {
            if (item.poster != null) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(item.name.take(36), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    modifier = Modifier.padding(10.dp), maxLines = 3)
            }
        }
        Column(
            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.nuvio.colors.textPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 3.dp),
            )
            val year = row.releaseYear()?.toString() ?: item.releaseInfo.orEmpty()
            val genres = item.genres.take(2).joinToString(" • ")
            val metadata = listOf(year, genres).filter { it.isNotBlank() }.joinToString(" • ")
            if (showPosterRating) {
                PosterMetadataRow(year, item.imdbRating, style = MaterialTheme.typography.bodySmall)
                if (genres.isNotBlank()) Text(
                    genres, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.nuvio.colors.textMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            } else if (metadata.isNotEmpty()) {
                Text(metadata, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.nuvio.colors.textMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            row.rating()?.takeUnless { showPosterRating }?.let {
                Text("IMDb ${item.imdbRating}", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.nuvio.colors.textPrimary)
            }
            if (row.provider.isNotBlank()) {
                Text(row.provider, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.nuvio.colors.textMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
