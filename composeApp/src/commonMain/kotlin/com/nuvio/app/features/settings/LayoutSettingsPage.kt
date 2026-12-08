package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nuvio.composeapp.generated.resources.compose_settings_page_font_size
import nuvio.composeapp.generated.resources.font_size_layout_entry_desc
import com.nuvio.app.core.ui.floatingNavigationGlowSupported
import com.nuvio.app.core.ui.labelRes
import com.nuvio.app.core.ui.CardDepthStyleRepository
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.PosterCardStyleRepository
import com.nuvio.app.features.cinemana.builtinCinemanaAvailable
import com.nuvio.app.features.details.MetaScreenSettingsRepository
import com.nuvio.app.features.search.AlwanSearchSettings
import com.nuvio.app.features.shuffle.EpisodeShuffleRepository
import com.nuvio.app.isIos
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_reset
import nuvio.composeapp.generated.resources.cn_layout_reset
import nuvio.composeapp.generated.resources.cn_layout_reset_description
import nuvio.composeapp.generated.resources.cn_layout_reset_done
import nuvio.composeapp.generated.resources.cn_vertical_search
import nuvio.composeapp.generated.resources.cn_vertical_search_summary
import nuvio.composeapp.generated.resources.collections_header
import nuvio.composeapp.generated.resources.compose_settings_page_continue_watching
import nuvio.composeapp.generated.resources.compose_settings_page_homescreen
import nuvio.composeapp.generated.resources.compose_settings_page_meta_screen
import nuvio.composeapp.generated.resources.compose_settings_page_poster_customization
import nuvio.composeapp.generated.resources.compose_settings_page_streams
import nuvio.composeapp.generated.resources.compose_settings_root_streams_description
import nuvio.composeapp.generated.resources.settings_appearance_continue_watching_description
import nuvio.composeapp.generated.resources.settings_appearance_liquid_glass
import nuvio.composeapp.generated.resources.settings_appearance_liquid_glass_description
import nuvio.composeapp.generated.resources.settings_appearance_nav_bar_style
import nuvio.composeapp.generated.resources.settings_appearance_poster_customization_description
import nuvio.composeapp.generated.resources.settings_appearance_section_detail_page
import nuvio.composeapp.generated.resources.settings_appearance_section_home
import nuvio.composeapp.generated.resources.settings_appearance_section_streams
import nuvio.composeapp.generated.resources.settings_content_discovery_collections_description
import nuvio.composeapp.generated.resources.settings_content_discovery_homescreen_description
import nuvio.composeapp.generated.resources.settings_content_discovery_meta_screen_description
import nuvio.composeapp.generated.resources.settings_nav_bar_glow_off
import nuvio.composeapp.generated.resources.settings_nav_bar_glow_on
import nuvio.composeapp.generated.resources.settings_nav_bar_summary
import nuvio.composeapp.generated.resources.shuffle_save_failed
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.layoutSettingsContent(
    isTablet: Boolean,
    liquidGlassNativeTabBarSupported: Boolean,
    onHomescreenClick: () -> Unit,
    onMetaScreenClick: () -> Unit,
    onStreamsClick: () -> Unit,
    onCollectionsClick: () -> Unit,
    onContinueWatchingClick: () -> Unit,
    onPosterCustomizationClick: () -> Unit,
    onFontSizeClick: () -> Unit,
) {
    item {
        var showSearchSettings by rememberSaveable { mutableStateOf(false) }
        var showLayoutReset by rememberSaveable { mutableStateOf(false) }
        val arabic = LocalLayoutDirection.current == LayoutDirection.Rtl
        SettingsSection(title=if(arabic) "التخطيط" else "Layout",isTablet=isTablet) {
            SettingsGroup(isTablet=isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.cn_vertical_search),
                    description = stringResource(Res.string.cn_vertical_search_summary),
                    isTablet = isTablet,
                    onClick = { showSearchSettings = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_font_size),
                    description = stringResource(Res.string.font_size_layout_entry_desc),
                    isTablet = isTablet,
                    onClick = onFontSizeClick,
                )
                if (builtinCinemanaAvailable) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.cn_layout_reset),
                        description = stringResource(Res.string.cn_layout_reset_description),
                        isTablet = isTablet,
                        onClick = { showLayoutReset = true },
                    )
                }
            }
        }
        if (showSearchSettings) {
            remember { AlwanSearchSettings.ensureLoaded() }
            VerticalSearchSettingsSheet(isTablet, onDismiss = { showSearchSettings = false })
        }
        if (showLayoutReset) {
            val done = stringResource(Res.string.cn_layout_reset_done)
            val shuffleSaveFailed = stringResource(Res.string.shuffle_save_failed)
            AlertDialog(
                onDismissRequest = { showLayoutReset = false },
                title = { Text(stringResource(Res.string.cn_layout_reset)) },
                text = { Text(stringResource(Res.string.cn_layout_reset_description)) },
                confirmButton = {
                    TextButton(onClick = {
                        showLayoutReset = false
                        if (EpisodeShuffleRepository.setAvailable(false)) {
                            MetaScreenSettingsRepository.resetCinemanaLayout()
                            PosterCardStyleRepository.resetToDefaults()
                            CardDepthStyleRepository.resetToDefaults()
                            AlwanSearchSettings.reset()
                            NuvioToastController.show(done)
                        } else {
                            NuvioToastController.show(shuffleSaveFailed)
                        }
                    }) { Text(stringResource(Res.string.action_reset)) }
                },
                dismissButton = {
                    TextButton(onClick = { showLayoutReset = false }) { Text(stringResource(Res.string.action_cancel)) }
                },
            )
        }
    }
    item {
        SettingsSection(
            title = stringResource(Res.string.settings_appearance_section_home),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_homescreen),
                    description = stringResource(Res.string.settings_content_discovery_homescreen_description),
                    isTablet = isTablet,
                    onClick = onHomescreenClick,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.collections_header),
                    description = stringResource(Res.string.settings_content_discovery_collections_description),
                    isTablet = isTablet,
                    onClick = onCollectionsClick,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_continue_watching),
                    description = stringResource(Res.string.settings_appearance_continue_watching_description),
                    isTablet = isTablet,
                    onClick = onContinueWatchingClick,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_poster_customization),
                    description = stringResource(Res.string.settings_appearance_poster_customization_description),
                    isTablet = isTablet,
                    onClick = onPosterCustomizationClick,
                )
            }
        }
    }
    item {
        SettingsSection(
            title = stringResource(Res.string.settings_appearance_section_streams),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_streams),
                    description = stringResource(Res.string.compose_settings_root_streams_description),
                    isTablet = isTablet,
                    onClick = onStreamsClick,
                )
            }
        }
    }
    item {
        SettingsSection(
            title = stringResource(Res.string.settings_appearance_section_detail_page),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_meta_screen),
                    description = stringResource(Res.string.settings_content_discovery_meta_screen_description),
                    isTablet = isTablet,
                    onClick = onMetaScreenClick,
                )
            }
        }
    }
    if (!isIos || liquidGlassNativeTabBarSupported) {
        item {
            var showNavBarStyleSheet by remember { mutableStateOf(false) }
            val selectedNavBarStyle by ThemeSettingsRepository.navBarStyle.collectAsStateWithLifecycle()
            val glowEnabled by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
            val alwaysVisible by ThemeSettingsRepository.navBarAlwaysVisible.collectAsStateWithLifecycle()
            val alwaysRemember by ThemeSettingsRepository.navBarAlwaysRemember.collectAsStateWithLifecycle()
            val liquidGlassNativeTabBarEnabled by ThemeSettingsRepository.liquidGlassNativeTabBarEnabled.collectAsStateWithLifecycle()
            val effectiveNavBarStyle = if (isTablet) NavBarStyle.COMPACT else selectedNavBarStyle
            val navBarStyleAvailable = !isIos
            SettingsSection(
                title = stringResource(Res.string.settings_appearance_nav_bar_style),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    if (liquidGlassNativeTabBarSupported) {
                        SettingsSwitchRow(
                            title = stringResource(Res.string.settings_appearance_liquid_glass),
                            description = stringResource(Res.string.settings_appearance_liquid_glass_description),
                            checked = liquidGlassNativeTabBarEnabled,
                            isTablet = isTablet,
                            onCheckedChange = ThemeSettingsRepository::setLiquidGlassNativeTabBar,
                        )
                    }
                    if (navBarStyleAvailable) {
                        if (liquidGlassNativeTabBarSupported) SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = stringResource(Res.string.settings_appearance_nav_bar_style),
                            description = if (floatingNavigationGlowSupported && effectiveNavBarStyle != NavBarStyle.CLASSIC) {
                                stringResource(
                                    Res.string.settings_nav_bar_summary,
                                    stringResource(effectiveNavBarStyle.labelRes),
                                    stringResource(if (glowEnabled) Res.string.settings_nav_bar_glow_on else Res.string.settings_nav_bar_glow_off),
                                )
                            } else {
                                stringResource(effectiveNavBarStyle.labelRes)
                            },
                            isTablet = isTablet,
                            onClick = { showNavBarStyleSheet = true },
                        )
                    }
                }
            }
            if (navBarStyleAvailable && showNavBarStyleSheet) {
                NavigationBarSettingsSheet(
                    isTablet = isTablet,
                    selectedStyle = effectiveNavBarStyle,
                    onStyleSelected = ThemeSettingsRepository::setNavBarStyle,
                    glowEnabled = glowEnabled,
                    onGlowChanged = ThemeSettingsRepository::setNavBarGlowEnabled,
                    alwaysVisible = alwaysVisible,
                    onAlwaysVisibleChanged = ThemeSettingsRepository::setNavBarAlwaysVisible,
                    alwaysRemember = alwaysRemember,
                    onAlwaysRememberChanged = ThemeSettingsRepository::setNavBarAlwaysRemember,
                    onDismiss = { showNavBarStyleSheet = false },
                )
            }
        }
    }
}
