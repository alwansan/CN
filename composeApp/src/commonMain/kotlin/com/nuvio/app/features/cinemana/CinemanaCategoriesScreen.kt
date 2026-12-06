package com.nuvio.app.features.cinemana

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioCardDepthSurface
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.SkeletonPoster
import com.nuvio.app.core.ui.nuvioCardDepth
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaCategoriesScreen(
    scrollToTopRequests: Flow<Unit>,
    onCategoryClick: (CinemanaCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = LocalScreenActive.current
    val listState = rememberLazyGridState()
    val cardStyle = rememberPosterCardStyleUiState()
    val colors = MaterialTheme.nuvio.colors
    val cornerRadius = cardStyle.cornerRadiusDp.dp
    val options by CinemanaBuiltinSettings.options.collectAsState()
    val covers = remember(options.level) { mutableStateMapOf<String, String?>() }
    var categories by remember(options.language, options.level) { mutableStateOf<List<CinemanaCategory>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }

    LaunchedEffect(active, retry, options.language, options.level) {
        if (!active || categories != null) return@LaunchedEffect
        failed = false
        try {
            categories = withTimeoutOrNull(25_000) { loadCinemanaCategories() }
            failed = categories == null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        }
    }
    LaunchedEffect(active, listState, scrollToTopRequests) {
        if (active) scrollToTopRequests.collect { listState.animateScrollToItem(0) }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(130.dp),
        state = listState,
        modifier = modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = nuvioSafeBottomPadding(20.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(Res.string.cn_categories_tab),
                style = MaterialTheme.typography.displaySmall,
                color = colors.textPrimary,
            )
        }
        val loaded = categories
        when {
            failed || loaded?.isEmpty() == true -> item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(if (failed) Res.string.cn_categories_failed else Res.string.cn_categories_empty),
                        color = colors.textMuted,
                    )
                    NuvioPrimaryButton(text = stringResource(Res.string.action_retry), onClick = {
                        categories = null
                        retry++
                    })
                }
            }
            loaded == null -> items(8) {
                SkeletonPoster(cornerRadius = cornerRadius, showLabels = false, aspectRatio = 16f / 10f)
            }
            else -> items(loaded, key = { it.id }) { category ->
                LaunchedEffect(category.id, category.image, active, options.level) {
                    if (active && category.image == null && !covers.containsKey(category.id)) {
                        try {
                            covers[category.id] = loadCinemanaCategoryCover(category.id)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // A missing cover must never prevent entering a category.
                        }
                    }
                }
                val image = category.image ?: covers[category.id]
                val shape = RoundedCornerShape(cornerRadius)
                Box(
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f)
                        .nuvioCardDepth(shape = shape, surface = NuvioCardDepthSurface.Posters)
                        .clip(shape).background(MaterialTheme.colorScheme.surface)
                        .clickable(role = Role.Button) { onCategoryClick(category) },
                ) {
                    if (image != null) {
                        AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))))
                    } else {
                        Icon(Icons.Rounded.GridView, null, Modifier.align(Alignment.Center),
                            tint = colors.textMuted)
                    }
                    Text(
                        text = category.name,
                        modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                        color = if (image == null) colors.textPrimary else Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
