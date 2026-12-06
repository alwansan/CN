package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.cinemanaSimilarPreviewColumns
import com.nuvio.app.features.home.HomeCatalogParser
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watching.application.WatchingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private sealed interface SimilarTitles {
    data object Loading : SimilarTitles
    data object Failed : SimilarTitles
    data class Loaded(val items: List<MetaPreview>) : SimilarTitles
}

@Composable
internal fun CinemanaSimilarTitles(
    meta: MetaDetails,
    showHeader: Boolean,
    showRatings: Boolean,
    previewCount: Int,
    horizontal: Boolean,
    horizontalScrollPadding: Dp,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onOpen: ((MetaPreview) -> Unit)?,
    onViewAll: ((List<MetaPreview>) -> Unit)?,
) {
    var refresh by remember(meta.id) { mutableIntStateOf(0) }
    val result by produceState<SimilarTitles>(SimilarTitles.Loading, meta.id, meta.type, refresh) {
        value = SimilarTitles.Loading
        value = try {
            val url = buildAddonResourceUrl(CINEMANA_MANIFEST, "related", meta.type, meta.id)
            val payload = withTimeoutOrNull(20_000L) { fetchBuiltinCinemana(url) }
            if (payload == null) SimilarTitles.Failed else SimilarTitles.Loaded(
                withContext(Dispatchers.Default) { HomeCatalogParser.parseCatalog(payload, maxItems = 40) },
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            SimilarTitles.Failed
        }
    }
    val current = result
    if (current is SimilarTitles.Loaded && current.items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHeader) DetailSectionTitle(stringResource(Res.string.details_more_like_this))
        when (current) {
            SimilarTitles.Loading -> NuvioLoadingIndicator(Modifier.align(Alignment.CenterHorizontally))
            SimilarTitles.Failed -> {
                Text(
                    stringResource(Res.string.cn_details_related_retry),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                NuvioPrimaryButton(text = stringResource(Res.string.action_retry), onClick = { refresh++ })
            }
            is SimilarTitles.Loaded -> {
                if (horizontal) {
                    DetailPosterRailSection(
                        title = stringResource(Res.string.details_more_like_this),
                        items = current.items,
                        watchedKeys = watchedKeys,
                        fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                        showHeader = false,
                        horizontalScrollPadding = horizontalScrollPadding,
                        onPosterClick = onOpen,
                    )
                } else {
                    DetailTitleGrid(
                        items = current.items.take(previewCount),
                        columns = cinemanaSimilarPreviewColumns(current.items.size, previewCount),
                        showRatings = showRatings,
                        watchedKeys = watchedKeys,
                        fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                        onOpen = onOpen,
                    )
                }
                if (onViewAll != null && (horizontal || current.items.size > previewCount)) {
                    NuvioPrimaryButton(
                        text = stringResource(Res.string.home_view_all),
                        onClick = { onViewAll(current.items) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun DetailTitleGrid(
    items: List<MetaPreview>,
    columns: Int,
    showRatings: Boolean,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onOpen: ((MetaPreview) -> Unit)?,
) {
    val posterRatings = com.nuvio.app.core.ui.rememberPosterCardStyleUiState().showImdbRating
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - 8.dp * (columns - 1)) / columns
        val imdbLogoWidth = (cardWidth * 0.20f).coerceIn(13.dp, 20.dp)
        val ratingSize = (cardWidth.value * 0.15f).coerceIn(10f, 13f).sp
        val ratingStyle = MaterialTheme.typography.labelMedium.copy(
            fontSize = ratingSize,
            lineHeight = ratingSize * 1.2f,
        )
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { item ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            NuvioPosterCard(
                                title = item.name,
                                imageUrl = item.poster,
                                modifier = Modifier.fillMaxWidth(),
                                detailLine = listOfNotNull(item.releaseInfo, item.genres.firstOrNull()).joinToString(" · "),
                                isWatched = WatchingState.isPosterWatched(watchedKeys, item, fullyWatchedSeriesKeys),
                                onClick = onOpen?.let { open -> { open(item) } },
                                imdbRating = item.imdbRating,
                            )
                            if (showRatings && !posterRatings) item.imdbRating?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0.0 }?.let { rating ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ImdbRatingSourceLabel(ratingStyle, logoWidth = imdbLogoWidth)
                                    Text(
                                        rating,
                                        style = ratingStyle,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
