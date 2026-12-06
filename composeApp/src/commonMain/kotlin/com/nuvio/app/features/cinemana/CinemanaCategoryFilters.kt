package com.nuvio.app.features.cinemana

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.core.ui.nuvio
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal enum class CinemanaCategorySort(
    val label: StringResource,
    private val descending: String,
    private val ascending: String,
) {
    Added(Res.string.cn_category_sort_added, "desc", "asc"),
    Released(Res.string.cn_category_sort_released, "r_desc", "r_asc"),
    EnglishTitle(Res.string.cn_category_sort_english, "en_title_desc", "en_title_asc"),
    ArabicTitle(Res.string.cn_category_sort_arabic, "ar_title_desc", "ar_title_asc"),
    Views(Res.string.cn_category_sort_views, "views_desc", "views_asc"),
    Rating(Res.string.cn_category_sort_rating, "rating_desc", "rating_asc"),
    Imdb(Res.string.cn_category_sort_imdb, "stars_desc", "stars_asc");

    fun nativeSort(ascendingOrder: Boolean): String = if (ascendingOrder) ascending else descending
}

@Composable
internal fun CinemanaCategoryFilters(
    category: CinemanaCategory,
    pager: PagerState,
    language: String,
    sort: CinemanaCategorySort,
    ascending: Boolean,
    onType: (Int) -> Unit,
    onLanguage: (String) -> Unit,
    onSort: (CinemanaCategorySort) -> Unit,
    onDirection: (Boolean) -> Unit,
) {
    val all = stringResource(Res.string.cn_category_all_languages)
    val languages = listOf(NuvioDropdownOption("", all)) + category.languages.map { NuvioDropdownOption(it.id, it.name) }
    val sorting = CinemanaCategorySort.entries.map { NuvioDropdownOption(it.name, stringResource(it.label)) }
    val directions = listOf(
        NuvioDropdownOption("descending", stringResource(Res.string.cn_category_descending)),
        NuvioDropdownOption("ascending", stringResource(Res.string.cn_category_ascending)),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CategoryTypeTabs(pager, onType, Modifier.align(Alignment.CenterHorizontally))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NuvioDropdownChip(
                title = stringResource(Res.string.cn_category_language),
                label = languages.firstOrNull { it.key == language }?.label ?: all,
                selectedKey = language,
                options = languages,
                enabled = category.languages.isNotEmpty(),
                onSelected = { onLanguage(it.key) },
                modifier = Modifier.weight(1f),
            )
            NuvioDropdownChip(
                title = stringResource(Res.string.cn_category_sort),
                label = stringResource(sort.label),
                selectedKey = sort.name,
                options = sorting,
                onSelected = { onSort(CinemanaCategorySort.valueOf(it.key)) },
                modifier = Modifier.weight(1.25f),
            )
            NuvioDropdownChip(
                title = stringResource(Res.string.cn_category_direction),
                label = directions[if (ascending) 1 else 0].label,
                selectedKey = directions[if (ascending) 1 else 0].key,
                options = directions,
                onSelected = { onDirection(it.key == "ascending") },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CategoryTypeTabs(pager: PagerState, onType: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    val segmentWidth = 104.dp
    val labels = listOf(Res.string.cn_category_movies, Res.string.cn_category_series)
    Box(modifier.selectableGroup()) {
        Box(
            Modifier.offset {
                val position = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                IntOffset((segmentWidth.toPx() * position).roundToInt(), 0)
            }.width(segmentWidth).height(48.dp)
                .background(colors.overlaySelected, CircleShape)
                .border(1.dp, colors.borderSelected, CircleShape),
        )
        Row {
            labels.forEachIndexed { page, label ->
                val selected = pager.currentPage == page
                val color by animateColorAsState(if (selected) colors.textPrimary else colors.textMuted)
                Box(
                    Modifier.width(segmentWidth).height(48.dp).clip(CircleShape)
                        .selectable(selected, role = Role.Tab, onClick = { onType(page) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(label), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}
