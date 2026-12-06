package com.nuvio.app.navigation

import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.AppScreenTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TabBackStackHistoryTest {
    @Test
    fun changingTabsRestoresBothStacksAndRetappingClearsOnlyTheSelectedStack() {
        val history = TabBackStackHistory()
        val title = DetailRoute(type = "movie", id = "1")
        val downloads = DownloadsRoute()
        val show = DownloadShowRoute("2", "Series")
        val active = mutableListOf<NavKey>(TabsRoute, title)

        history.switch(active, AppScreenTab.Home, AppScreenTab.Library)
        assertEquals(listOf<NavKey>(TabsRoute), active)
        active.addAll(listOf(downloads, show))

        history.switch(active, AppScreenTab.Library, AppScreenTab.Home)
        assertEquals(listOf<NavKey>(TabsRoute, title), active)
        active.removeAt(active.lastIndex)
        history.switch(active, AppScreenTab.Home, AppScreenTab.Library)
        assertEquals(listOf<NavKey>(TabsRoute, downloads, show), active)
        history.switch(active, AppScreenTab.Library, AppScreenTab.Home)
        assertEquals(listOf<NavKey>(TabsRoute), active)
    }

    @Test
    fun identicalDestinationsInDifferentTabsKeepSeparateNavigationStateKeys() {
        val history = TabBackStackHistory()
        val detail = DetailRoute(type = "movie", id = "1")
        val active = mutableListOf<NavKey>(TabsRoute, detail)
        fun keys(tab: AppScreenTab) = history.entries(
            active, tab, { route -> NavEntry(route) {} }, { _, entry -> entry },
        ).map { it.contentKey }
        val home = keys(AppScreenTab.Home)

        history.switch(active, AppScreenTab.Home, AppScreenTab.Search)
        active.add(detail)
        val search = keys(AppScreenTab.Search)
        assertEquals(home.first(), search.first())
        assertEquals(home.last(), search.last())
        assertNotEquals(home.last(), search[1])
        history.switch(active, AppScreenTab.Search, AppScreenTab.Home)
        assertEquals(home + search[1], keys(AppScreenTab.Home))
        history.clear()
        assertEquals(home, keys(AppScreenTab.Home))
    }
}
