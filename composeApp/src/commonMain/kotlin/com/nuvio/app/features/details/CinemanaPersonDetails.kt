package com.nuvio.app.features.details

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.cinemana.isCinemanaVideoId
import com.nuvio.app.features.home.HomeCatalogParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
private data class CinemanaPerson(
    val id: String,
    val name: String,
    val role: String? = null,
    val photo: String? = null,
    val originalPhoto: String? = null,
)

private val personJson = Json { ignoreUnknownKeys = true }

internal suspend fun fetchCinemanaPerson(id: String): PersonDetail? {
    if (!isCinemanaVideoId(id)) return null
    val url = buildAddonResourceUrl(CINEMANA_MANIFEST, "person", "person", id)
    val payload = withTimeoutOrNull(20_000L) { fetchBuiltinCinemana(url) } ?: return null
    return withContext(Dispatchers.Default) { parseCinemanaPerson(payload, id) }
}

internal fun parseCinemanaPerson(payload: String, expectedId: String): PersonDetail? {
    val profile = personJson.parseToJsonElement(payload).jsonObject["person"] ?: return null
    val person = personJson.decodeFromJsonElement<CinemanaPerson>(profile)
    if (person.id != expectedId || person.name.isBlank()) return null
    val credits = HomeCatalogParser.parseCatalog(payload)
    return PersonDetail(
        tmdbId = 0,
        name = person.name,
        biography = null,
        birthday = null,
        deathday = null,
        placeOfBirth = null,
        profilePhoto = person.photo,
        knownFor = person.role,
        movieCredits = credits.filter { it.type == "movie" },
        tvCredits = credits.filter { it.type == "series" },
        originalProfilePhoto = person.originalPhoto,
    )
}
