package com.nuvio.app

import android.content.Intent
import android.content.res.Configuration
import com.nuvio.app.features.autosync.AutoSyncPreferencesAndroid
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect

import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.diagnostics.SentryInitializer
import com.nuvio.app.core.deeplink.handleAppUrl
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.storage.AlwanSearchPreferences
import com.nuvio.app.core.storage.LocalProfileFiles
import com.nuvio.app.core.storage.LocalProfileFolder
import com.nuvio.app.features.localaccount.CinemanaAccountStorage
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.collection.CollectionMobileSettingsStorage
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.downloads.DownloadsLiveStatusPlatform
import com.nuvio.app.features.downloads.CinemanaStoragePrompt
import com.nuvio.app.features.downloads.DownloadsPlatformDownloader
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.library.LibraryDisplaySettingsStorage
import com.nuvio.app.features.membership.MemberAssetStorage
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.details.MetaScreenSettingsStorage
import com.nuvio.app.features.home.HomeCatalogSettingsStorage
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationsStorage
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.PlayerTrackPreferenceStorage
import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.SubtitleFileCache
import com.nuvio.app.features.player.PlayerPictureInPictureManager
import com.nuvio.app.features.player.PipRemoteActionReceiver
import com.nuvio.app.features.p2p.P2pSettingsStorage
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.plugins.PluginStorage
import com.nuvio.app.features.profiles.AvatarStorage
import com.nuvio.app.features.profiles.AvatarRepository
import com.nuvio.app.features.profiles.AvatarCatalogItem
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.details.SeasonViewModeStorage
import com.nuvio.app.features.search.DiscoverSelectionStorage
import com.nuvio.app.features.search.SearchHistoryStorage
import com.nuvio.app.features.settings.SentrySettingsStorage
import com.nuvio.app.features.settings.AppIconPlatform
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktCommentsStorage
import com.nuvio.app.features.trakt.TraktLibraryStorage
import com.nuvio.app.features.trakt.TraktSettingsStorage
import com.nuvio.app.features.mdblist.PlatformMdbListAuthPersistence
import com.nuvio.app.features.mdblist.PlatformMdbListSyncStorage
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.simkl.SimklAuthStorage
import com.nuvio.app.features.simkl.SimklSyncStorage
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.core.ui.CardDepthStyleStorage
import com.nuvio.app.core.ui.PosterCardStyleStorage
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.streams.StreamLinkCacheStorage
import com.nuvio.app.features.streams.StreamBadgeSettingsStorage
import com.nuvio.app.features.streams.BingeGroupCacheStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesStorage
import com.nuvio.app.features.watchprogress.ResumePromptStorage
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("DEPRECATION")
internal fun android.view.Window.restoreFullWindowLayout() {
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(this, false)
    statusBarColor = android.graphics.Color.TRANSPARENT
    navigationBarColor = android.graphics.Color.TRANSPARENT
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        isStatusBarContrastEnforced = false
        isNavigationBarContrastEnforced = false
    }
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        val mode = if (android.os.Build.VERSION.SDK_INT >= 30)
            android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (attributes.layoutInDisplayCutoutMode != mode) {
            attributes = attributes.apply { layoutInDisplayCutoutMode = mode }
        }
    }
}

open class MainActivity : AppCompatActivity() {
    private var pipRemoteActionReceiver: PipRemoteActionReceiver? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.restoreFullWindowLayout()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.restoreFullWindowLayout()
        val pendingImport = LocalProfileFiles.needsStartupImport(applicationContext)
        if (pendingImport || LocalProfileFolder.shouldRestoreAtStartup(applicationContext)) {
            var restoring = true
            splash.setKeepOnScreenCondition { restoring }
            lifecycleScope.launch {
                val restoredAccount = withContext(Dispatchers.IO) {
                    runCatching {
                        val ready = pendingImport || LocalProfileFolder.stageAtStartup(applicationContext)
                        if (ready) {
                            CinemanaAccountStorage.transaction {
                                LocalProfileFiles.applyPending(applicationContext)
                                CinemanaAccountStorage.initialize(applicationContext, reload = true)
                            }
                        }
                        ready
                    }
                        .onFailure { android.util.Log.w("CNProfileFiles", "Unable to apply staged local profile archive") }
                        .getOrDefault(false)
                }
                withContext(Dispatchers.IO) { DownloadsPlatformDownloader.scheduler(applicationContext) }
                startApplication(restoredAccount)
                restoring = false
            }
        } else {
            var loading = true
            splash.setKeepOnScreenCondition { loading }
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { DownloadsPlatformDownloader.scheduler(applicationContext) }
                startApplication()
                loading = false
            }
        }
    }

    private fun startApplication(restoredAccount: Boolean = false) {
        ThemeSettingsStorage.initialize(applicationContext)
        AppIconPlatform.initialize(applicationContext)
        SentrySettingsStorage.initialize(applicationContext)
        SentryInitializer.start(application)
        AutoSyncPreferencesAndroid.initialize(applicationContext) // AutoSync hook
        window.setBackgroundDrawableResource(R.color.nuvio_background)
        pipRemoteActionReceiver = PipRemoteActionReceiver.register(this)
        SyncClientIdentityStorage.initialize(applicationContext)
        AddonHttpClientProvider.initialize(applicationContext)
        AlwanSearchPreferences.restore(applicationContext)
        AddonStorage.initialize(applicationContext)
        AuthStorage.initialize(applicationContext)
        LocalProfileFolder.initialize(applicationContext)
        ServerConfigurationStorage.initialize(applicationContext)
        LibraryStorage.initialize(applicationContext)
        WatchedStorage.initialize(applicationContext)
        MetaScreenSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.shuffle.EpisodeShuffleStorage.initialize(applicationContext)
        HomeCatalogSettingsStorage.initialize(applicationContext)
        PlayerSettingsStorage.initialize(applicationContext)
        PlayerTrackPreferenceStorage.initialize(applicationContext)
        P2pSettingsStorage.initialize(applicationContext)
        P2pStreamingEngine.initialize(applicationContext)
        ExternalPlayerPlatform.initialize(applicationContext)
        SubtitleFileCache.initialize(applicationContext)
        ProfileStorage.initialize(applicationContext)
        AvatarStorage.initialize(applicationContext)
        val cpAvatar = LocalProfileFiles.cpAvatarFile(applicationContext)
        AvatarRepository.installLocalAvatars(
            cinemanaAvatars + listOfNotNull(cpAvatar.takeIf { it.isFile }?.let {
                AvatarCatalogItem(
                    id = LocalProfileFiles.CP_AVATAR_ID,
                    displayName = "Cinemana",
                    localImageUrl = it.toURI().toString(),
                )
            }),
        )
        ProfilePinCacheStorage.initialize(applicationContext)
        MemberAssetStorage.initialize(applicationContext)
        DiscoverSelectionStorage.initialize(applicationContext)
        SearchHistoryStorage.initialize(applicationContext)
        SeasonViewModeStorage.initialize(applicationContext)
        PosterCardStyleStorage.initialize(applicationContext)
        CustomPosterUrlStorage.initialize(applicationContext)
        CardDepthStyleStorage.initialize(applicationContext)
        DebridSettingsStorage.initialize(applicationContext)
        TmdbSettingsStorage.initialize(applicationContext)
        MdbListSettingsStorage.initialize(applicationContext)
        TraktAuthStorage.initialize(applicationContext)
        TraktCommentsStorage.initialize(applicationContext)
        TraktLibraryStorage.initialize(applicationContext)
        TraktSettingsStorage.initialize(applicationContext)
        PlatformMdbListAuthPersistence.initialize(applicationContext)
        ServerStorage.initialize(applicationContext)
        PlatformMdbListSyncStorage.initialize(applicationContext)
        SimklAuthStorage.initialize(applicationContext)
        SimklSyncStorage.initialize(applicationContext)
        LibraryDisplaySettingsStorage.initialize(applicationContext)
        ContinueWatchingPreferencesStorage.initialize(applicationContext)
        ResumePromptStorage.initialize(applicationContext)
        ContinueWatchingEnrichmentStorage.initialize(applicationContext)
        EpisodeReleaseNotificationsStorage.initialize(applicationContext)
        WatchProgressStorage.initialize(applicationContext)
        StreamLinkCacheStorage.initialize(applicationContext)
        StreamBadgeSettingsStorage.initialize(applicationContext)
        BingeGroupCacheStorage.initialize(applicationContext)
        PluginStorage.initialize(applicationContext)
        CollectionMobileSettingsStorage.initialize(applicationContext)
        CollectionStorage.initialize(applicationContext)
        DownloadsStorage.initialize(applicationContext)
        DownloadsPlatformDownloader.initialize(applicationContext)
        DownloadsLiveStatusPlatform.initialize(applicationContext)
        com.nuvio.app.features.cinemana.CinemanaBatchDownloads.initialize(applicationContext)
        AndroidAppUpdaterPlatform.initialize(applicationContext)
        PlatformLocalAccountDataCleaner.initialize(applicationContext)
        EpisodeReleaseNotificationPlatform.initialize(applicationContext)
        EpisodeReleaseNotificationPlatform.bindActivity(this)
        CinemanaAccountStorage.initialize(applicationContext)
        if (restoredAccount) {
            val profiles = com.nuvio.app.features.profiles.ProfileRepository
            if (profiles.loadCachedProfiles()) {
                profiles.state.value.activeProfile?.let { profiles.selectProfile(it.profileIndex) }
            }
            com.nuvio.app.features.downloads.CinemanaDownloadLimits.initialize(applicationContext, reload = true)
            LocalProfileFolder.accountApplied()
        }
        CinemanaAccountStorage.startForegroundChecks(applicationContext, restoredAccount)
        handleIncomingAppIntent(intent)

        setContent {
            DownloadsPlatformDownloader.RestoreCinemanaDownloads(verifyBytes = restoredAccount)
            App()
            CinemanaStoragePrompt()
            LaunchedEffect(Unit) { DownloadsLiveStatusPlatform.requestPermission(atStartup = true) }
        }
    }

    override fun onStop() {
        super.onStop()
        LocalProfileFolder.requestSync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingAppIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PlayerPictureInPictureManager.onUserLeaveHint(this)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PlayerPictureInPictureManager.onPictureInPictureModeChanged(this, isInPictureInPictureMode)
    }

    override fun onDestroy() {
        EpisodeReleaseNotificationPlatform.unbindActivity(this)
        val receiver = pipRemoteActionReceiver
        if (receiver != null) {
            runCatching { unregisterReceiver(receiver) }
            pipRemoteActionReceiver = null
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        if (EpisodeReleaseNotificationPlatform.handlePermissionRequestResult(requestCode, grantResults)) {
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun handleIncomingAppIntent(intent: Intent?) {
        val appUrl = (intent?.dataString ?: intent?.getStringExtra(LinkActivity.EXTRA_LINK))?.trim().orEmpty()
        if (appUrl.isBlank()) return
        handleAppUrl(appUrl)
    }
}

// Android asset URLs let the existing Coil-based profile picker display images offline.
private val cinemanaAvatars = listOf(
    AvatarCatalogItem(id = "cn:fox", displayName = "Fox", bgColor = "#A54928", sortOrder = 0,
        localImageUrl = "file:///android_asset/cn-avatars/fox.svg"),
    AvatarCatalogItem(id = "cn:cat", displayName = "Cat", bgColor = "#53538A", sortOrder = 1,
        localImageUrl = "file:///android_asset/cn-avatars/cat.svg"),
    AvatarCatalogItem(id = "cn:owl", displayName = "Owl", bgColor = "#3F6258", sortOrder = 2,
        localImageUrl = "file:///android_asset/cn-avatars/owl.svg"),
    AvatarCatalogItem(id = "cn:bear", displayName = "Bear", bgColor = "#6B463F", sortOrder = 3,
        localImageUrl = "file:///android_asset/cn-avatars/bear.svg"),
    AvatarCatalogItem(id = "cn:rabbit", displayName = "Rabbit", bgColor = "#7A4973", sortOrder = 4,
        localImageUrl = "file:///android_asset/cn-avatars/rabbit.svg"),
    AvatarCatalogItem(id = "cn:robot", displayName = "Robot", bgColor = "#35678F", sortOrder = 5,
        localImageUrl = "file:///android_asset/cn-avatars/robot.svg"),
    AvatarCatalogItem(id = "cn:panda", displayName = "Panda", bgColor = "#41647A", sortOrder = 6,
        localImageUrl = "file:///android_asset/cn-avatars/panda.svg"),
    AvatarCatalogItem(id = "cn:frog", displayName = "Frog", bgColor = "#3B756B", sortOrder = 7,
        localImageUrl = "file:///android_asset/cn-avatars/frog.svg"),
)
