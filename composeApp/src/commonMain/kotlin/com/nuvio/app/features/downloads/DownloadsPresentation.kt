package com.nuvio.app.features.downloads

import com.nuvio.app.core.ui.DefaultFastScrollbarOpacity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

@Serializable
internal enum class DownloadSort { Date, Title, Episode, Size }

@Serializable
internal enum class DownloadEpisodeRating { White, Yellow, Disabled }

@Serializable
internal data class DownloadGroupInfo(
    val name: String = "",
    val artwork: String = "",
    val note: String = "",
)

@Serializable
internal data class PersonalDownloadGroup(
    val id: String,
    val info: DownloadGroupInfo,
    val itemIds: Set<String> = emptySet(),
)

@Serializable
internal data class DownloadsPresentation(
    val itemHeight: Int = 125,
    val itemSpacing: Int = 3,
    val showArtwork: Boolean = true,
    val showEpisode: Boolean = false,
    val showStatus: Boolean = true,
    val itemScrollbarOpacity: Int = DefaultFastScrollbarOpacity,
    val episodeRating: DownloadEpisodeRating = DownloadEpisodeRating.White,
    val groupColumns: Int = 2,
    val horizontalGroups: Boolean = false,
    val groupArtSize: Int = 180,
    val showGroupArtwork: Boolean = true,
    val showGroupStats: Boolean = true,
    val sort: DownloadSort = DownloadSort.Title,
    val ascending: Boolean = true,
    val nextGroup: Int = 1,
    val personalGroups: List<PersonalDownloadGroup> = emptyList(),
    val groupInfo: Map<String, DownloadGroupInfo> = emptyMap(),
    val hiddenMembers: Map<String, Set<String>> = emptyMap(),
) {
    fun groups(items: List<DownloadItem>): List<DownloadGroup> {
        val automatic = items.groupBy { "work:${it.parentMetaType}:${it.parentMetaId}" }.mapNotNull { (id, members) ->
            val visible = members.filterNot { it.id in hiddenMembers[id].orEmpty() }
            if (visible.isEmpty()) null else DownloadGroup(id, groupInfo[id] ?: DownloadGroupInfo(), ordered(visible))
        }
        val byId = items.associateBy(DownloadItem::id)
        val personal = personalGroups.map { DownloadGroup(it.id, it.info, ordered(it.itemIds.mapNotNull(byId::get))) }
        val groups = automatic + personal
        val compared = when (sort) {
            DownloadSort.Date -> groups.sortedBy { it.items.maxOfOrNull(DownloadItem::createdAtEpochMs) ?: 0L }
            DownloadSort.Title -> groups.sortedBy { it.title.lowercase() }
            DownloadSort.Episode -> groups.sortedWith(compareBy<DownloadGroup> { group ->
                group.items.minOfOrNull { it.seasonNumber ?: Int.MAX_VALUE } ?: Int.MAX_VALUE
            }.thenBy { group -> group.items.minOfOrNull { it.episodeNumber ?: Int.MAX_VALUE } ?: Int.MAX_VALUE })
            DownloadSort.Size -> groups.sortedBy(DownloadGroup::bytes)
        }
        return if (ascending) compared else compared.asReversed()
    }

    fun ordered(items: List<DownloadItem>): List<DownloadItem> {
        val compared = when (sort) {
            DownloadSort.Date -> items.sortedBy(DownloadItem::createdAtEpochMs)
            DownloadSort.Title -> items.sortedWith(compareBy<DownloadItem> { it.title.lowercase() }
                .then(downloadSeriesEpisodeComparator))
            DownloadSort.Episode -> items.sortedForSeriesDownloads()
            DownloadSort.Size -> items.sortedBy { it.totalBytes ?: it.downloadedBytes }
        }
        return if (ascending) compared else compared.asReversed()
    }

    fun createGroup(info: DownloadGroupInfo) = copy(
        personalGroups = personalGroups + PersonalDownloadGroup("personal:$nextGroup", info),
        nextGroup = nextGroup + 1,
    )

    fun editGroup(id: String, info: DownloadGroupInfo) = if (id.startsWith("personal:")) {
        copy(personalGroups = personalGroups.map { if (it.id == id) it.copy(info = info) else it })
    } else copy(groupInfo = groupInfo + (id to info))

    fun setMembership(group: String, item: String, included: Boolean) = copy(personalGroups = personalGroups.map {
        if (it.id != group) it else it.copy(itemIds = if (included) it.itemIds + item else it.itemIds - item)
    })

    fun forgetGroups(groups: List<DownloadGroup>) = copy(
        personalGroups = personalGroups.filterNot { group -> groups.any { it.id == group.id } },
        groupInfo = groupInfo - groups.map(DownloadGroup::id).toSet(),
        hiddenMembers = hiddenMembers + groups.filterNot { it.isPersonal }.associate {
            it.id to (hiddenMembers[it.id].orEmpty() + it.items.map(DownloadItem::id))
        },
    )

    fun removeItemReferences(removed: Set<String>) = copy(
        personalGroups = personalGroups.map { it.copy(itemIds = it.itemIds - removed) },
        hiddenMembers = hiddenMembers.mapValues { (_, ids) -> ids - removed }.filterValues { it.isNotEmpty() },
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun load(profile: Int): DownloadsPresentation =
            DownloadsStorage.loadPresentation(profile)?.let { payload ->
                runCatching {
                    val stored = json.parseToJsonElement(payload).jsonObject
                    val decoded = json.decodeFromString(serializer(), payload)
                    if ("sort" in stored || "ascending" in stored) {
                        decoded.copy(
                            sort = if ("sort" in stored) decoded.sort else DownloadSort.Date,
                            ascending = if ("ascending" in stored) decoded.ascending else false,
                        )
                    } else decoded
                }.getOrNull()
            } ?: DownloadsPresentation()

        fun save(profile: Int, value: DownloadsPresentation) =
            DownloadsStorage.savePresentation(profile, json.encodeToString(serializer(), value))
    }
}

internal data class DownloadGroup(val id: String, val info: DownloadGroupInfo, val items: List<DownloadItem>) {
    val isPersonal get() = id.startsWith("personal:")
    val title get() = info.name.ifBlank { items.firstOrNull()?.title.orEmpty() }
    val artwork get() = buildList {
        add(info.artwork)
        items.firstNotNullOfOrNull { it.localPoster }?.let(::add)
        items.firstNotNullOfOrNull { it.localEpisodeThumbnail ?: it.localFrame }?.let(::add)
        items.firstNotNullOfOrNull { it.poster ?: it.background }?.let(::add)
    }.filter(String::isNotBlank).distinct()
    val bytes get() = items.sumOf { it.totalBytes ?: it.downloadedBytes }
    val completedCount get() = items.count { it.status == DownloadStatus.Completed }
}
