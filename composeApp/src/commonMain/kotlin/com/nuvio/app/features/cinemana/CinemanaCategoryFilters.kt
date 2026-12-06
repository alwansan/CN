package com.nuvio.app.features.cinemana

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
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
    contentType: String,
    language: String,
    sort: CinemanaCategorySort,
    ascending: Boolean,
    onType: (String) -> Unit,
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
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(Res.string.cn_category_movies), selected = contentType == "movie", onClick = { onType("movie") })
            Chip(stringResource(Res.string.cn_category_series), selected = contentType == "series", onClick = { onType("series") })
        }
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
