package com.nuvio.app.features.cinemana

import com.nuvio.app.features.catalog.CatalogTarget
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CinemanaCategory(
    val id: String,
    val name: String,
    val image: String? = null,
    val description: String? = null,
    val languages: List<CinemanaCategoryLanguage> = emptyList(),
    val movieCatalogId: String,
    val seriesCatalogId: String,
) {
    fun catalog(type: String, language: String? = null, sort: String? = null) = CatalogTarget.Addon(
        manifestUrl = CINEMANA_MANIFEST,
        contentType = type,
        catalogId = if (type == "series") seriesCatalogId else movieCatalogId,
        supportsPagination = true,
        language = language,
        sort = sort,
    )
}

@Serializable
internal data class CinemanaCategoryLanguage(val id: String, val name: String)

@Serializable
private data class CategoryIndex(val categories: List<CinemanaCategory>)

@Serializable
private data class CategoryCover(val image: String? = null)

private val categoriesJson = Json { ignoreUnknownKeys = true }

// Provider IDs are stable across languages and catalog ordering.
private val hiddenCategoryIds = setOf("149", "152", "155", "158", "161", "164", "167", "170", "173", "0")

internal suspend fun loadCinemanaCategories(): List<CinemanaCategory> =
    categoriesJson.decodeFromString<CategoryIndex>(
        fetchBuiltinCinemana("https://cinemana.internal/native/categories.json"),
    ).categories.filterNot { it.id in hiddenCategoryIds }

internal suspend fun loadCinemanaCategoryCover(id: String): String? =
    categoriesJson.decodeFromString<CategoryCover>(
        fetchBuiltinCinemana("https://cinemana.internal/native/category-cover/${id.encodeURLPathPart()}.json"),
    ).image
