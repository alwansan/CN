package com.nuvio.app.features.home.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.rememberAsyncImagePainter
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.components.RatingsRow
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.HomeHeroState
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cn_home_featured_cover_details
import nuvio.composeapp.generated.resources.cn_home_groups
import nuvio.composeapp.generated.resources.cn_home_featured_page
import nuvio.composeapp.generated.resources.cn_home_show_fewer_groups
import nuvio.composeapp.generated.resources.home_view_all
import nuvio.composeapp.generated.resources.home_view_details
import nuvio.composeapp.generated.resources.media_movie
import nuvio.composeapp.generated.resources.media_series
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaHomeHero(
    state: HomeHeroState,
    showMetadata: Boolean,
    onItemClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val items = state.items
    if (items.isEmpty()) return
    val pager = key(items.size) {
        rememberPagerState(
            initialPage = if (items.size == 1) 0 else Int.MAX_VALUE / 2 / items.size * items.size,
            pageCount = { if (items.size == 1) 1 else Int.MAX_VALUE },
        )
    }
    val scope = rememberCoroutineScope()
    ScreenActivityEffect(pager.settledPage, items.size) { active ->
        if (!active || items.size < 2) return@ScreenActivityEffect
        delay(6500)
        while (pager.isScrollInProgress) delay(100)
        pager.animateScrollToPage(pager.currentPage + 1)
    }

    val coverTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 20.dp
    val indicatorBand = if (items.size > 1) 46.dp else 16.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val coverHeight = (maxWidth * 0.46f).coerceIn(165.dp, 390.dp) + coverTopPadding
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().height(coverHeight + indicatorBand),
        ) { page ->
            val item = items[page % items.size]
            CinemanaHeroSlide(
                item = item,
                state = state,
                coverHeight = coverHeight,
                coverTopPadding = coverTopPadding,
                indicatorBand = indicatorBand,
                showTitle = showTitle,
                showMetadata = showMetadata,
                openDetails = onItemClick?.let { { it(item) } },
            )
        }
        if (items.size > 1) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.indices.forEach { index ->
                    val currentPage = pager.currentPage
                    val targetPage = heroPageForItem(currentPage, index, items.size)
                    val offset = abs(heroPageOffset(pager, targetPage))
                    val fraction = (1f - minOf(offset, items.size - offset)).coerceIn(0f, 1f)
                    val isSelected = currentPage % items.size == index
                    val label = stringResource(Res.string.cn_home_featured_page, index + 1, items.size)
                    HomeHeroPageIndicator(
                        activeFraction = fraction,
                        modifier = Modifier.semantics {
                            selected = isSelected
                            contentDescription = label
                        }.clickable(role = Role.Tab) {
                            scope.launch { pager.animateScrollToPage(targetPage) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CinemanaHeroSlide(
    item: MetaPreview,
    state: HomeHeroState,
    coverHeight: Dp,
    coverTopPadding: Dp,
    indicatorBand: Dp,
    showTitle: Boolean,
    showMetadata: Boolean,
    openDetails: (() -> Unit)?,
) {
    val background = MaterialTheme.nuvio.colors.background
    val artwork = rememberAsyncImagePainter(item.banner)
    Box(Modifier.fillMaxSize().clipToBounds().background(background)) {
        Image(
            painter = artwork,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1.12f
                scaleY = 1.12f
                alpha = 0.7f
            }.blur(18.dp),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to background.copy(alpha = 0.32f),
                    0.62f to Color.Transparent,
                    1f to background.copy(alpha = 0.28f),
                ),
            ),
        )
        Image(
            painter = artwork,
            contentDescription = stringResource(Res.string.cn_home_featured_cover_details, item.name),
            alignment = Alignment.TopCenter,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(coverHeight).padding(top = coverTopPadding)
                .clickable(enabled = openDetails != null, role = Role.Button) { openDetails?.invoke() }
                .blendCoverEdges(artwork),
        )
        Box(
            Modifier.fillMaxSize().padding(top = coverTopPadding).background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.42f to Color.Transparent,
                    0.76f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Black.copy(alpha = 0.35f),
                ),
            ),
        )
        // The backdrop continues through the indicators; the fade finishes at the home surface.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(indicatorBand + 12.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Black.copy(alpha = 0.68f),
                        1f to background,
                    ),
                ),
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = 16.dp, end = 32.dp, bottom = indicatorBand + 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showTitle) {
                    Text(
                        text = item.name,
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        modifier = Modifier.clickable(enabled = openDetails != null) { openDetails?.invoke() },
                        color = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                        shape = CircleShape,
                    ) {
                        Text(
                            stringResource(Res.string.home_view_details),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (showMetadata) {
                        CinemanaHeroMetadata(
                            item, state.showImdbRating, state.showMdbListRatings, Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

// Fade only the fitted artwork's edges; the enlarged copy stays visible underneath.
private fun Modifier.blendCoverEdges(artwork: Painter): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val sourceSize = artwork.intrinsicSize
        val coverHeight = if (sourceSize != Size.Unspecified && sourceSize.width > 0f) {
            minOf(size.height, size.width * sourceSize.height / sourceSize.width)
        } else {
            size.height
        }.coerceAtLeast(1f)
        val feather = (16.dp.toPx() / coverHeight).coerceAtMost(0.2f)
        val mask = Brush.verticalGradient(
            0f to Color.Transparent,
            feather to Color.White,
            1f - feather to Color.White,
            1f to Color.Transparent,
            endY = coverHeight,
        )
        onDrawWithContent {
            drawContent()
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun CinemanaHeroMetadata(
    item: MetaPreview,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    modifier: Modifier,
) {
    val type = stringResource(if (item.type == "series") Res.string.media_series else Res.string.media_movie)
    val labels = listOfNotNull(
        type,
        item.genres.firstOrNull(),
        formatRuntimeForDisplay(item.runtime),
        item.releaseInfo?.let(::formatReleaseDateForDisplay),
        item.language,
    ).filter(String::isNotBlank).distinct()
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEach { label ->
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val ratings = if (showMdbListRatings) item.externalRatings else emptyList()
        if (ratings.isEmpty() && showImdbRating) {
            item.imdbRating?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { HeroImdbRating(formatOneDecimal(it)) }
        }
        ratings.take(3).forEach { RatingsRow(listOf(it), maxItems = 1) }
    }
}

@Composable
internal fun CinemanaHomeGroups(
    groups: List<HomeCatalogSection>,
    sectionPadding: Dp,
    onGroupClick: ((HomeCatalogSection) -> Unit)?,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val preview = groups.takeLast(5)
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = sectionPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(Res.string.cn_home_groups),
            color = tokens.colors.textPrimary,
            style = MaterialTheme.typography.titleLarge,
        )
        (if (expanded) groups else preview).forEach { group ->
            NuvioSurfaceCard(
                modifier = Modifier.clip(tokens.shapes.card)
                    .border(1.dp, tokens.colors.borderSubtle, tokens.shapes.card)
                    .clickable(enabled = onGroupClick != null, role = Role.Button) { onGroupClick?.invoke(group) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val cover = group.items.firstOrNull()
                    AsyncImage(
                        model = cover?.landscapePoster ?: cover?.poster,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(80.dp).aspectRatio(1.5f).clip(tokens.shapes.compactCard)
                            .background(tokens.colors.surfaceCard),
                    )
                    Text(
                        text = group.title,
                        color = tokens.colors.textPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (onGroupClick != null) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        if (groups.size > preview.size) {
            NuvioPrimaryButton(
                text = stringResource(if (expanded) Res.string.cn_home_show_fewer_groups else Res.string.home_view_all),
                onClick = { expanded = !expanded },
            )
        }
    }
}
