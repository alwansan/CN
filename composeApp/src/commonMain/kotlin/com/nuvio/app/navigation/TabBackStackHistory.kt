package com.nuvio.app.navigation

import androidx.compose.runtime.mutableStateMapOf
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.AppScreenTab

/** The visible stack keeps the shared tabs root; only child routes park when changing tabs. */
internal class TabBackStackHistory {
    private val parked = mutableStateMapOf<AppScreenTab, List<NavKey>>()

    fun switch(active: MutableList<NavKey>, from: AppScreenTab, to: AppScreenTab) {
        if (from == to || active.firstOrNull() != TabsRoute) return
        val outgoing = active.drop(1)
        if (outgoing.isNotEmpty()) parked[from] = outgoing
        active.subList(1, active.size).clear()
        parked.remove(to)?.let(active::addAll)
    }

    fun clear() = parked.clear()

    fun entries(
        active: List<NavKey>,
        tab: AppScreenTab,
        entryProvider: (NavKey) -> NavEntry<NavKey>,
        decorate: (NavKey, NavEntry<NavKey>) -> NavEntry<NavKey>,
    ): List<NavEntry<NavKey>> = buildList {
        fun entry(route: NavKey, owner: AppScreenTab, position: Int): NavEntry<NavKey> {
            val original = entryProvider(route)
            val scoped = if (route == TabsRoute) original else NavEntry(
                key = route,
                contentKey = "${owner.name}:$position:${original.contentKey}",
                metadata = original.metadata,
            ) { original.Content() }
            return decorate(route, scoped)
        }
        active.forEachIndexed { index, route -> add(entry(route, tab, index)) }
        // Keep these decorated so Navigation3 saves their state instead of treating a tab switch as a pop.
        parked.forEach { (owner, routes) ->
            routes.forEachIndexed { index, route -> add(entry(route, owner, index + 1)) }
        }
    }
}
