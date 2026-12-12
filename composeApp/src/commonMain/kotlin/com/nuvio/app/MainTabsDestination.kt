package com.nuvio.app

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.localaccount.CinemanaAccount
import com.nuvio.app.features.settings.CinemanaAccountAvatar

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.LocalNuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioClassicNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.cinemana.builtinCinemanaAvailable
import com.nuvio.app.features.profiles.ProfileSwitcherTab
import com.nuvio.app.features.settings.NavBarStyle
import dev.chrisbanes.haze.HazeState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.cn_categories_tab
import nuvio.composeapp.generated.resources.sidebar_library
import nuvio.composeapp.generated.resources.sidebar_search
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MainTabsDestination(
    selectedTab: AppScreenTab,
    initialHomeReady: Boolean,
    rootRouteActive: Boolean,
    isTabletLayout: Boolean,
    useNativeBottomTabs: Boolean,
    navBarStyle: NavBarStyle,
    navBarScrollState: NuvioNavBarScrollState,
    classicNavigationItems: List<FloatingNavigationItem>,
    showClassicNavigation: Boolean,
    requests: AppTabRequests,
    state: AppTabState,
    actions: (isTabletLayout: Boolean) -> AppTabActions,
    onBack: () -> Unit,
) {
    PlatformBackHandler(enabled = rootRouteActive, onBack = onBack)

    val tabActions = remember(actions, isTabletLayout) { actions(isTabletLayout) }
    val usesClassic = !isTabletLayout && !useNativeBottomTabs && navBarStyle == NavBarStyle.CLASSIC
    Scaffold(
        modifier = Modifier.fillMaxSize().alpha(if (initialHomeReady) 1f else 0f),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (usesClassic && showClassicNavigation) {
                NuvioClassicNavigationBar {
                    classicNavigationItems.forEach { item ->
                        when {
                            item.icon != null -> NavItem(item.selected, item.onClick, item.icon, item.label)
                            item.drawable != null -> NavItem(item.selected, item.onClick, item.drawable, item.label)
                            item.content != null -> NavItem(item.selected, item.onClick) { item.content.invoke(item.onClick) }
                            else -> Unit
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val adaptive = !isTabletLayout && !useNativeBottomTabs && navBarStyle == NavBarStyle.ADAPTIVE
        CompositionLocalProvider(
            LocalNuvioBottomNavigationOverlayPadding provides when {
                useNativeBottomTabs -> 49.dp
                !isTabletLayout && !usesClassic -> 72.dp
                else -> 0.dp
            },
            LocalNuvioNavBarScrollState provides navBarScrollState,
        ) {
            AppTabHost(
                selectedTab = selectedTab,
                requests = requests,
                state = state,
                actions = tabActions,
                modifier = Modifier.fillMaxSize()
                    .then(if (adaptive) Modifier.nestedScroll(navBarScrollState.nestedScrollConnection) else Modifier)
                    .padding(innerPadding),
            )
        }
    }
}

@Composable
internal fun mainNavigationItems(
    selectedTab: AppScreenTab,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
    hazeState: HazeState? = null,
    popupBelowAnchor: Boolean = false,
): List<FloatingNavigationItem> = listOfNotNull(
    FloatingNavigationItem(
        selected = selectedTab == AppScreenTab.Home,
        onClick = { onTabSelected(AppScreenTab.Home) },
        icon = Icons.Filled.Home,
        label = stringResource(Res.string.compose_nav_home),
    ),
    if (builtinCinemanaAvailable) FloatingNavigationItem(
        selected = selectedTab == AppScreenTab.Categories,
        onClick = { onTabSelected(AppScreenTab.Categories) },
        icon = Icons.Rounded.GridView,
        label = stringResource(Res.string.cn_categories_tab),
    ) else null,
    FloatingNavigationItem(
        selected = selectedTab == AppScreenTab.Search,
        onClick = { onTabSelected(AppScreenTab.Search) },
        drawable = Res.drawable.sidebar_search,
        label = stringResource(Res.string.compose_nav_search),
    ),
    FloatingNavigationItem(
        selected = selectedTab == AppScreenTab.Library,
        onClick = { onTabSelected(AppScreenTab.Library) },
        drawable = Res.drawable.sidebar_library,
        label = stringResource(Res.string.compose_nav_library),
    ),
    FloatingNavigationItem(
        selected = selectedTab == AppScreenTab.Settings,
        onClick = { onTabSelected(AppScreenTab.Settings) },
        label = stringResource(Res.string.compose_nav_profile),
        content = { onClick ->
            ProfileSwitcherTab(
                selected = selectedTab == AppScreenTab.Settings,
                onClick = onClick,
                onProfileSelected = onProfileSelected,
                onAddProfileRequested = onAddProfileRequested,
                hazeState = hazeState,
                popupBelowAnchor = popupBelowAnchor,
                triggerContent = if (builtinCinemanaAvailable) {
                    {
                        val account by CinemanaAccount.changes.collectAsStateWithLifecycle()
                        CinemanaAccountAvatar(account.avatarVersion, Modifier.size(28.dp))
                    }
                } else null,
            )
        },
    ),
)
