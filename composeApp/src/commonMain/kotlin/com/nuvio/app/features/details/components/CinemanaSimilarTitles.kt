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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.details.MetaDetails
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
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onOpen: ((MetaPreview) -> Unit)?,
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
                Text(stringResource(Res.string.cn_details_related_retry), style = MaterialTheme.typography.bodyMedium)
                NuvioPrimaryButton(text = stringResource(Res.string.action_retry), onClick = { refresh++ })
            }
            is SimilarTitles.Loaded -> {
                var expanded by rememberSaveable(meta.id) { mutableStateOf(false) }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth < 400.dp) 2 else 3
                    val previewCount = columns * 2
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val visible = if (expanded) current.items else current.items.take(previewCount)
                        visible.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { item ->
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        NuvioPosterCard(
                                            title = item.name,
                                            imageUrl = item.poster,
                                            modifier = Modifier.fillMaxWidth(),
                                            detailLine = listOfNotNull(item.releaseInfo, item.genres.firstOrNull()).joinToString(" · "),
                                            isWatched = WatchingState.isPosterWatched(watchedKeys, item, fullyWatchedSeriesKeys),
                                            onClick = onOpen?.let { open -> { open(item) } },
                                        )
                                        if (showRatings) item.imdbRating?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0.0 }?.let { rating ->
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                ImdbRatingSourceLabel(MaterialTheme.typography.labelSmall)
                                                Text(rating, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        if (!expanded && current.items.size > previewCount) {
                            NuvioPrimaryButton(text = stringResource(Res.string.home_view_all), onClick = { expanded = true })
                        }
                    }
                }
            }
        }
    }
}
