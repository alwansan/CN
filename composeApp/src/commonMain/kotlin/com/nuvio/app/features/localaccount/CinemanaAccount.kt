package com.nuvio.app.features.localaccount

import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.notifications.releaseDateIso
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watched.WatchedItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable
internal enum class AccountList { Notifications, Subscriptions, Favorites, Later, Watched }

@Serializable
internal enum class AccountSort { Newest, Oldest, Title, Release, Subscription, Viewed }

@Serializable
internal data class AccountListSettings(
    val sort: AccountSort = AccountSort.Newest,
    val showImage: Boolean = true,
    val showDate: Boolean = true,
    val showElapsed: Boolean = true,
    val showReceived: Boolean = false,
    val showEpisode: Boolean = true,
    val confirmDeletion: Boolean = true,
    val notificationLimit: Int = 100,
    val sendAlerts: Boolean = true,
)

@Serializable
internal data class AccountEntry(
    val id: String,
    val type: String,
    val title: String,
    val artwork: String? = null,
    val videoId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val released: String? = null,
    val added: Long = 0L,
    val subscribed: Long = 0L,
    val needsBaseline: Boolean = false,
    val viewed: Long = 0L,
) {
    val key get() = "$type/$id/${videoId.orEmpty()}"
    val episodeOrder get() = (season ?: 0).toLong() * 1_000_000 + (episode ?: 0)
}

@Serializable
internal data class CinemanaAccountState(
    val accountId: String = "",
    val name: String = "",
    val avatarVersion: Long = 0L,
    val lists: Map<AccountList, List<AccountEntry>> = emptyMap(),
    val settings: Map<AccountList, AccountListSettings> = emptyMap(),
    val pendingAlerts: List<AccountEntry> = emptyList(),
) {
    fun entries(list: AccountList) = lists[list].orEmpty()
    fun options(list: AccountList) = settings[list] ?: AccountListSettings()

    fun ordered(list: AccountList): List<AccountEntry> {
        val order = when (options(list).sort) {
            AccountSort.Newest -> compareByDescending<AccountEntry> { it.added }
            AccountSort.Oldest -> compareBy { it.added }
            AccountSort.Title -> compareBy { it.title.lowercase() }
            AccountSort.Release -> compareByDescending { releaseDateIso(it.released) }
            AccountSort.Subscription -> compareByDescending { it.subscribed }
            AccountSort.Viewed -> compareByDescending { it.viewed }
        }
        return entries(list).sortedWith(order.thenByDescending { it.added })
    }

    fun withEntries(list: AccountList, entries: List<AccountEntry>): CinemanaAccountState {
        val limit = options(list).notificationLimit
        val retained = if (list == AccountList.Notifications && limit > 0) {
            entries.sortedByDescending { it.added }.take(limit)
        } else entries
        return copy(lists = lists + (list to retained))
    }
}

internal expect object CinemanaAccountStorage {
    fun save(state: CinemanaAccountState)
    fun subscriptionsChanged(active: Boolean)
    fun transaction(block: () -> Unit)
}

internal object CinemanaAccount {
    private val state = MutableStateFlow(CinemanaAccountState())
    val changes = state.asStateFlow()

    fun restore(restored: CinemanaAccountState) {
        state.value = restored
        CinemanaAccountStorage.subscriptionsChanged(restored.entries(AccountList.Subscriptions).isNotEmpty())
    }

    private fun change(transform: (CinemanaAccountState) -> CinemanaAccountState) = CinemanaAccountStorage.transaction {
        val previous = state.value
        val next = transform(previous)
        if (next != previous) {
            CinemanaAccountStorage.save(next)
            state.value = next
        }
    }

    fun setName(name: String) = change { it.copy(name = name.filterNot(Char::isISOControl).take(80)) }
    fun avatarChanged() = change { it.copy(avatarVersion = it.avatarVersion + 1) }

    fun toggle(list: AccountList, entry: AccountEntry) {
        change { current ->
            val previous = current.entries(list)
            val match = previous.firstOrNull {
                if (list == AccountList.Subscriptions) it.id == entry.id && it.type == entry.type
                else it.key == entry.key
            }
            if (match == null) current.withEntries(list, listOf(entry) + previous)
            else current.withEntries(list, previous - match).let { updated ->
                if (list == AccountList.Subscriptions) updated.copy(
                    pendingAlerts = updated.pendingAlerts.filterNot { it.id == entry.id && it.type == entry.type },
                ) else updated
            }
        }
        if (list == AccountList.Subscriptions) {
            CinemanaAccountStorage.subscriptionsChanged(state.value.entries(list).isNotEmpty())
        }
    }

    fun remove(list: AccountList, entry: AccountEntry) {
        change {
            val updated = it.withEntries(list, it.entries(list).filterNot { row -> row.key == entry.key })
            if (list == AccountList.Notifications) updated.copy(pendingAlerts = updated.pendingAlerts.filterNot { row -> row.key == entry.key })
            else if (list == AccountList.Subscriptions) updated.copy(pendingAlerts = updated.pendingAlerts.filterNot { row -> row.id == entry.id && row.type == entry.type })
            else updated
        }
        if (list == AccountList.Subscriptions) {
            CinemanaAccountStorage.subscriptionsChanged(state.value.entries(list).isNotEmpty())
        }
    }

    fun settings(list: AccountList, transform: (AccountListSettings) -> AccountListSettings) = change {
        val options = transform(it.options(list))
        val updated = it.copy(settings = it.settings + (list to options)).withEntries(list, it.entries(list))
        if (list == AccountList.Notifications && !options.sendAlerts) updated.copy(pendingAlerts = emptyList()) else updated
    }

    fun completed(item: WatchedItem) {
        val row = AccountEntry(
            item.id, item.type, item.name, item.poster, item.videoId.takeIf { item.season != null && item.episode != null },
            item.season, item.episode, added = item.markedAtEpochMs,
        )
        change { it.withEntries(AccountList.Watched, listOf(row) + it.entries(AccountList.Watched).filterNot { old -> old.key == row.key }) }
    }

    /** Commit the cursor and inbox together; a dismissed inbox entry cannot be rediscovered. */
    fun recordReleases(subscription: AccountEntry, meta: MetaDetails) = change { current ->
        val subscriptions = current.entries(AccountList.Subscriptions)
        if (subscription !in subscriptions) return@change current
        val episodes = meta.releasedAccountEpisodes()
        val newest = episodes.lastOrNull() ?: return@change current
        if (subscription.needsBaseline) {
            return@change current.withEntries(AccountList.Subscriptions, subscriptions.map {
                if (it == subscription) newest.copy(added = it.added) else it
            })
        }
        if (newest.episodeOrder <= subscription.episodeOrder) return@change current
        val discovered = episodes.filter { it.episodeOrder > subscription.episodeOrder }
            .map { it.copy(subscribed = subscription.added) }.asReversed()
        current.withEntries(AccountList.Subscriptions, subscriptions.map {
            if (it == subscription) newest.copy(added = it.added) else it
        }).withEntries(AccountList.Notifications, (discovered + current.entries(AccountList.Notifications)).distinctBy(AccountEntry::key))
            .let { updated ->
                if (current.options(AccountList.Notifications).sendAlerts) {
                    updated.copy(pendingAlerts = (updated.pendingAlerts + discovered).distinctBy(AccountEntry::key))
                } else updated
            }
    }

    fun alertDelivered(key: String) = change { it.copy(pendingAlerts = it.pendingAlerts.filterNot { row -> row.key == key }) }

    fun viewed(entry: AccountEntry) = change {
        it.withEntries(AccountList.Notifications, it.entries(AccountList.Notifications).map { row ->
            if (row.key == entry.key) row.copy(viewed = EpisodeReleaseDatePlatform.nowEpochMs()) else row
        })
    }
}

internal fun MetaDetails.accountEntry(video: MetaVideo? = null) = AccountEntry(
    id, type, name, video?.thumbnail ?: poster, video?.id, video?.season, video?.episode,
    video?.title, video?.released, EpisodeReleaseDatePlatform.nowEpochMs(),
)

internal fun MetaDetails.releasedAccountEpisodes(): List<AccountEntry> {
    val today = CurrentDateProvider.todayIsoDate()
    return videos.asSequence()
        .filter { it.available && it.season != null && (it.episode ?: 0) > 0 }
        .filter { releaseDateIso(it.released)?.let { date -> date <= today } ?: true }
        .map { accountEntry(it) }
        .distinctBy(AccountEntry::episodeOrder)
        .sortedBy(AccountEntry::episodeOrder)
        .toList()
}
