package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.features.downloads.DownloadDetailsTarget
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsLibraryPanel
import com.nuvio.app.features.downloads.DownloadsScreen
import com.nuvio.app.navigation.DownloadShowRoute
import com.nuvio.app.navigation.DownloadsRoute
import com.nuvio.app.navigation.LibraryDownloadRoute
import com.nuvio.app.navigation.NuvioNavigator
import kotlinx.coroutines.flow.emptyFlow

@Composable
internal fun DownloadsDestination(
    route: DownloadsRoute,
    navController: NuvioNavigator,
    useNativeNavigation: Boolean,
    onOpenDownload: (DownloadItem) -> Unit,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    DownloadsScreen(
        onBack = onBack,
        onOpenDownload = onOpenDownload,
        onNavigateToShow = if (useNativeNavigation) {
            { showId, title -> navController.navigate(DownloadShowRoute(showId, title)) }
        } else {
            null
        },
    )
}

@Composable
internal fun DownloadShowDestination(
    route: DownloadShowRoute,
    navController: NuvioNavigator,
    onOpenDownload: (DownloadItem) -> Unit,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    DownloadsScreen(
        onBack = onBack,
        onOpenDownload = onOpenDownload,
        initialShowId = route.showId,
        onBackFromShow = onBack,
    )
}

@Composable
internal fun LibraryDownloadDestination(
    route: LibraryDownloadRoute,
    navController: NuvioNavigator,
    onPlay: (DownloadItem) -> Unit,
    onDetails: (DownloadDetailsTarget) -> Unit,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    DownloadsLibraryPanel(
        requestedItemId = route.itemId,
        onPlay = onPlay,
        onDetails = onDetails,
        scrollToTopRequests = emptyFlow(),
        header = { groupTitle, groupBack, actions ->
            NuvioScreenHeader(
                title = groupTitle ?: route.title,
                modifier = Modifier.padding(horizontal = 16.dp),
                onBack = groupBack ?: onBack,
                actions = actions,
            )
        },
    )
}
