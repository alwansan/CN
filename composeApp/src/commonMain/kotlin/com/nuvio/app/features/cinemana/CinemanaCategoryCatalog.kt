package com.nuvio.app.features.cinemana

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.features.catalog.CatalogGrid
import com.nuvio.app.features.catalog.CatalogHeader
import com.nuvio.app.features.catalog.CatalogSession
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.launch

private val categoryTypes = listOf("movie", "series")

@Composable
internal fun CinemanaCategoryCatalog(
    category: CinemanaCategory,
    onBack: () -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
    onPosterLongClick: (MetaPreview) -> Unit,
) {
    val pager = rememberPagerState { categoryTypes.size }
    val sessions = remember(category.id) { List(categoryTypes.size) { CatalogSession() } }
    DisposableEffect(sessions) {
        onDispose { sessions.forEach { it.clear() } }
    }
    val scope = rememberCoroutineScope()
    var language by rememberSaveable(category.id) { mutableStateOf("") }
    var sort by rememberSaveable(category.id) { mutableStateOf(CinemanaCategorySort.Added) }
    var ascending by rememberSaveable(category.id) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CatalogHeader(category.name, category.description.orEmpty(), onBack) {
            CinemanaCategoryFilters(
                category = category,
                pager = pager,
                language = language,
                sort = sort,
                ascending = ascending,
                onType = { page -> scope.launch { pager.animateScrollToPage(page) } },
                onLanguage = { language = it },
                onSort = { sort = it },
                onDirection = { ascending = it },
            )
        }
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { page ->
            val target = category.catalog(categoryTypes[page], language.ifEmpty { null }, sort.nativeSort(ascending))
            CatalogGrid(
                target = target,
                onPosterClick = onPosterClick,
                onPosterLongClick = onPosterLongClick,
                repository = sessions[page],
                alwaysShowImdbRating = true,
            )
        }
    }
}
