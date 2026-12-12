package com.nuvio.app.features.localaccount

import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.notifications.releaseDateIso
import com.nuvio.app.features.watchprogress.CurrentDateProvider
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
    val checkIntervalMinutes: Int = 15,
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
    val importedKnownEpisodes: Set<String> = emptySet(),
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
    fun options(list: AccountList) = settings[list] ?: when (list) {
        AccountList.Subscriptions, AccountList.Favorites -> AccountListSettings(showDate = false, showEpisode = false)
        AccountList.Watched -> AccountListSettings(notificationLimit = 0)
        else -> AccountListSettings()
    }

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
        val retained = if ((list == AccountList.Notifications || list == AccountList.Watched) && limit > 0) {
            entries.sortedByDescending { it.added }.take(limit)
        } else entries
        return copy(lists = lists + (list to retained))
    }
}

internal expect object CinemanaAccountStorage {
    fun save(state: CinemanaAccountState)
    fun subscriptionsChanged(active: Boolean, intervalMinutes: Int)
    fun transaction(block: () -> Unit)
}

internal object CinemanaAccount {
    private val state = MutableStateFlow(CinemanaAccountState())
    val changes = state.asStateFlow()

    fun restore(restored: CinemanaAccountState) {
        state.value = restored
        scheduleChecks()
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
            scheduleChecks()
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
            scheduleChecks()
        }
    }

    fun settings(list: AccountList, transform: (AccountListSettings) -> AccountListSettings) {
        change {
            val options = transform(it.options(list))
            val updated = it.copy(settings = it.settings + (list to options)).withEntries(list, it.entries(list))
            if (list == AccountList.Notifications && !options.sendAlerts) updated.copy(pendingAlerts = emptyList()) else updated
        }
        if (list == AccountList.Notifications) scheduleChecks()
    }

    private fun scheduleChecks() {
        val current = state.value
        CinemanaAccountStorage.subscriptionsChanged(
            current.entries(AccountList.Subscriptions).isNotEmpty(),
            current.options(AccountList.Notifications).checkIntervalMinutes.coerceIn(0, 120),
        )
    }

    fun completed(entry: AccountEntry) = change { current ->
        val history = current.entries(AccountList.Watched)
        if (history.any { it.key == entry.key && entry.added - it.added < 15_000 }) current
        else current.withEntries(AccountList.Watched, listOf(entry) + history.filterNot { it.key == entry.key })
    }

    /** Commit the cursor and inbox together; a dismissed inbox entry cannot be rediscovered. */
    fun recordReleases(subscription: AccountEntry, meta: MetaDetails, accountId: String = state.value.accountId) = change { current ->
        val subscriptions = current.entries(AccountList.Subscriptions)
        if (current.accountId != accountId || subscription !in subscriptions) return@change current
        val episodes = meta.releasedAccountEpisodes()
        val newest = episodes.lastOrNull() ?: return@change current
        val baseline = if (subscription.needsBaseline) {
            episodes.lastOrNull { it.videoId in subscription.importedKnownEpisodes }?.episodeOrder
                ?: newest.episodeOrder
        } else subscription.episodeOrder
        if (!subscription.needsBaseline && newest.episodeOrder <= baseline) return@change current
        val discovered = episodes.filter { it.episodeOrder > baseline }
            .filterNot { episode -> current.entries(AccountList.Notifications).any { it.key == episode.key } }
            .map { it.copy(subscribed = subscription.added) }.asReversed()
        current.withEntries(AccountList.Subscriptions, subscriptions.map {
            if (it == subscription) newest.copy(added = it.added) else it
        }).withEntries(AccountList.Notifications, (discovered + current.entries(AccountList.Notifications)).distinctBy(AccountEntry::key))
            .let { updated ->
                if (discovered.isNotEmpty() && current.options(AccountList.Notifications).sendAlerts) {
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
