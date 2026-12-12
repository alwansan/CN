package com.nuvio.app.features.localaccount

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CinemanaAccountTest {
    private val parent = AccountEntry("alwan.cinemana:1", "series", "Show")

    @Test
    fun favoritesUseTheWorkAndWatchLaterKeepsMultipleEpisodes() {
        CinemanaAccount.restore(CinemanaAccountState())
        CinemanaAccount.toggle(AccountList.Favorites, parent)
        CinemanaAccount.toggle(AccountList.Later, parent.copy(videoId = "first", season = 1, episode = 1))
        CinemanaAccount.toggle(AccountList.Later, parent.copy(videoId = "second", season = 1, episode = 2))
        CinemanaAccount.toggle(AccountList.Favorites, parent)
        assertTrue(CinemanaAccount.changes.value.entries(AccountList.Favorites).isEmpty())
        assertEquals(setOf("first", "second"), CinemanaAccount.changes.value.entries(AccountList.Later).map { it.videoId }.toSet())
    }

    @Test
    fun advancingAcrossASplitSeasonCannotResendADismissedNotification() {
        val baseline = parent.copy(videoId = "old", season = 1, episode = 15)
        CinemanaAccount.restore(CinemanaAccountState(lists = mapOf(AccountList.Subscriptions to listOf(baseline))))
        val meta = MetaDetails(parent.id, parent.type, parent.title, videos = listOf(
            MetaVideo("future", "Future", released = "2999-01-01", season = 2, episode = 2),
            MetaVideo("new", "New", released = "2024-01-01", season = 2, episode = 1),
            MetaVideo("old", "Old", released = "2023-01-01", season = 1, episode = 15),
            MetaVideo("not-available", "Unavailable", available = false, season = 3, episode = 1),
        ))
        CinemanaAccount.recordReleases(baseline, meta)
        val state = CinemanaAccount.changes.value
        val notification = state.entries(AccountList.Notifications).single()
        assertEquals("new", notification.videoId)
        assertEquals("new", state.entries(AccountList.Subscriptions).single().videoId)
        assertEquals(listOf(notification), state.pendingAlerts)
        CinemanaAccount.remove(AccountList.Notifications, notification)
        CinemanaAccount.recordReleases(baseline, meta)
        CinemanaAccount.recordReleases(state.entries(AccountList.Subscriptions).single(), meta)
        assertTrue(CinemanaAccount.changes.value.entries(AccountList.Notifications).isEmpty())
        assertTrue(CinemanaAccount.changes.value.pendingAlerts.isEmpty())
    }

    @Test
    fun importedSubscriptionWithoutAnOrdinalSeedsInsteadOfFloodingInbox() {
        val imported = parent.copy(needsBaseline = true)
        CinemanaAccount.restore(CinemanaAccountState(lists = mapOf(AccountList.Subscriptions to listOf(imported))))
        val meta = MetaDetails(parent.id, parent.type, parent.title, videos = listOf(
            MetaVideo("latest", "Latest", season = 3, episode = 4),
        ))
        CinemanaAccount.recordReleases(imported, meta)
        val state = CinemanaAccount.changes.value
        assertEquals("latest", state.entries(AccountList.Subscriptions).single().videoId)
        assertFalse(state.entries(AccountList.Subscriptions).single().needsBaseline)
        assertTrue(state.entries(AccountList.Notifications).isEmpty())
    }

    @Test
    fun importedKnownEpisodesDeliverOnlyReleasesAfterTheSavedBaseline() {
        val imported = parent.copy(needsBaseline = true, importedKnownEpisodes = setOf("known"))
        CinemanaAccount.restore(CinemanaAccountState(lists = mapOf(AccountList.Subscriptions to listOf(imported))))
        val meta = MetaDetails(parent.id, parent.type, parent.title, videos = listOf(
            MetaVideo("older", "Older", season = 1, episode = 1),
            MetaVideo("known", "Known", season = 1, episode = 2),
            MetaVideo("new", "New", season = 1, episode = 3),
        ))
        CinemanaAccount.recordReleases(imported, meta)
        val state = CinemanaAccount.changes.value
        assertEquals("new", state.entries(AccountList.Notifications).single().videoId)
        assertEquals("new", state.entries(AccountList.Subscriptions).single().videoId)
        assertEquals(emptySet(), state.entries(AccountList.Subscriptions).single().importedKnownEpisodes)
    }

    @Test
    fun notificationRetentionDoesNotDependOnVisibleSort() {
        val rows = (1..103).map { parent.copy(videoId = "$it", added = it.toLong()) }
        val latest = CinemanaAccountState(settings = mapOf(AccountList.Notifications to AccountListSettings(sort = AccountSort.Oldest)))
            .withEntries(AccountList.Notifications, rows)
        assertEquals(100, latest.entries(AccountList.Notifications).size)
        assertEquals(4L, latest.ordered(AccountList.Notifications).first().added)
        val unlimited = CinemanaAccountState(settings = mapOf(AccountList.Notifications to AccountListSettings(notificationLimit = 0)))
            .withEntries(AccountList.Notifications, rows)
        assertEquals(rows.size, unlimited.entries(AccountList.Notifications).size)
    }
}
