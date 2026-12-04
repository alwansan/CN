package com.nuvio.app.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.features.details.components.RatingsRow
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.HomeHeroState
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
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
) {
    val items = state.items
    if (items.isEmpty()) return
    val pager = rememberPagerState(pageCount = { items.size })
    val scope = rememberCoroutineScope()
    ScreenActivityEffect(pager.settledPage, items.size) { active ->
        if (!active || items.size < 2) return@ScreenActivityEffect
        delay(6500)
        while (pager.isScrollInProgress) delay(100)
        pager.animateScrollToPage((pager.currentPage + 1) % items.size)
    }

    Column(
        modifier = modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top)),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val bannerHeight = (maxWidth * 0.46f).coerceIn(165.dp, 390.dp)
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().height(bannerHeight),
                key = { "${items[it].type}:${items[it].id}" },
            ) { page ->
                val item = items[page]
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AsyncImage(
                        model = item.banner,
                        contentDescription = null,
                        alignment = Alignment.TopCenter,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.93f))),
                        ),
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .padding(start = 16.dp, end = 32.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = item.name,
                                color = Color.White,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.clickable(enabled = onItemClick != null) { onItemClick?.invoke(item) },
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
        }
        if (items.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                items.indices.forEach { index ->
                    val isSelected = pager.currentPage == index
                    val label = stringResource(Res.string.cn_home_featured_page, index + 1, items.size)
                    Box(
                        modifier = Modifier.size(24.dp).semantics {
                            selected = isSelected
                            contentDescription = label
                        }.clickable {
                            scope.launch { pager.animateScrollToPage(index) }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(if (isSelected) 9.dp else 6.dp).clip(CircleShape).background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        }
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
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = sectionPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.cn_home_groups), style = MaterialTheme.typography.titleLarge)
        (if (expanded) groups else preview).forEach { group ->
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = onGroupClick != null) { onGroupClick?.invoke(group) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val cover = group.items.firstOrNull()
                AsyncImage(
                    model = cover?.landscapePoster ?: cover?.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.width(96.dp).aspectRatio(1.5f).clip(RoundedCornerShape(12.dp)),
                )
                Text(group.title, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (groups.size > preview.size) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (expanded) Res.string.cn_home_show_fewer_groups else Res.string.home_view_all))
            }
        }
    }
}
