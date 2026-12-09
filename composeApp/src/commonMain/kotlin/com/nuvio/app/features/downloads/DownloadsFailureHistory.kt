package com.nuvio.app.features.downloads

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DownloadDetailsTarget(
    val workId: String,
    val workType: String,
    val workTitle: String,
    val episodeId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
)

internal val DownloadItem.detailsTarget: DownloadDetailsTarget
    get() = DownloadDetailsTarget(
        parentMetaId, parentMetaType, title, videoId.takeIf { parentMetaType == "series" },
        seasonNumber, episodeNumber, episodeTitle,
    )

@Serializable
internal enum class DownloadFailureReason { Transfer, MissingEpisode, MissingQuality, Provider, Admission }

@Serializable
internal data class DownloadFailure(
    val id: String,
    val target: DownloadDetailsTarget,
    val reason: DownloadFailureReason,
    val message: String? = null,
)

/** Accessed on the main thread, including batch updates handed off by WorkManager. */
internal object DownloadsFailureHistory {
    @Serializable
    private data class History(
        val entries: List<DownloadFailure> = emptyList(),
        val seenTransfers: Map<String, Long> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow<Map<Int, List<DownloadFailure>>>(emptyMap())
    val entries = state.asStateFlow()

    private fun update(profile: Int, transform: (History) -> History) {
        val before = DownloadsStorage.loadFailures(profile)?.let { payload ->
            runCatching { json.decodeFromString<History>(payload) }.getOrNull()
        } ?: History()
        val after = transform(before)
        if (before != after) DownloadsStorage.saveFailures(profile, json.encodeToString(History.serializer(), after))
        if (state.value[profile] != after.entries) state.value = state.value + (profile to after.entries)
    }

    fun syncTransfers(profile: Int, items: List<DownloadItem>) = update(profile) { history ->
        val failed = items.filter { it.status == DownloadStatus.Failed }
        val newEntries = failed.filter { history.seenTransfers[it.id] != it.updatedAtEpochMs }.map {
            DownloadFailure("transfer:${it.id}:${it.updatedAtEpochMs}", it.detailsTarget, DownloadFailureReason.Transfer, it.errorMessage)
        }
        history.copy(
            entries = newEntries + history.entries,
            seenTransfers = failed.associate { it.id to it.updatedAtEpochMs },
        )
    }

    fun record(profile: Int, failures: List<DownloadFailure>) {
        if (failures.isNotEmpty()) update(profile) { history ->
            history.copy(entries = (failures + history.entries).distinctBy(DownloadFailure::id))
        }
    }

    fun dismiss(profile: Int, ids: Set<String>) = update(profile) { history ->
        history.copy(entries = history.entries.filterNot { it.id in ids })
    }
}
