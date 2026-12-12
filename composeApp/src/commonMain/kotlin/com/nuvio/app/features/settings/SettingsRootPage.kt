package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.localaccount.CinemanaAccount
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.settingsRootContent(
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
    category: SettingsCategory? = null,
) {
    listOf(SettingsCategory.You, SettingsCategory.Look, SettingsCategory.Watch, SettingsCategory.System)
        .filter { category == null || it == category || category == SettingsCategory.Services && it == SettingsCategory.System }
        .forEach { group ->
        item(key = group.name) {
            SettingsGroup(isTablet = isTablet) {
                when (group) {
                    SettingsCategory.You -> {
                        val account by CinemanaAccount.changes.collectAsState()
                        SettingsNavigationRow(
                            title = stringResource(Res.string.cn_account_local),
                            description = account.name.ifBlank { stringResource(Res.string.cn_account_default_name) },
                            isTablet = isTablet,
                            leadingContent = { CinemanaAccountAvatar(account.avatarVersion, Modifier.size(44.dp)) },
                            onClick = { onPageClick(SettingsPage.LocalAccount) },
                        )
                        SettingsPage.entries.filter { it.accountList != null }.forEach { page ->
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsPageRow(page, null, isTablet, onPageClick)
                        }
                    }
                    SettingsCategory.Look -> {
                        SettingsPageRow(
                            page = SettingsPage.Appearance,
                            description = Res.string.settings_appearance_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.Layout,
                            description = Res.string.compose_settings_root_layout_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                    SettingsCategory.Watch -> {
                        SettingsPageRow(
                            page = SettingsPage.Playback,
                            description = Res.string.settings_playback_subtitle,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                    SettingsCategory.System, SettingsCategory.Services -> {
                        SettingsPageRow(
                            page = SettingsPage.Advanced,
                            description = Res.string.compose_settings_root_advanced_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                }
            }
        }
    }
    settingsFooterContent(isTablet = isTablet)
}

internal fun LazyListScope.advancedNuvioPages(
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
    onSwitchProfileClick: (() -> Unit)?,
    onWatchPartyClick: (() -> Unit)?,
) {
    item("advanced-nuvio-pages") {
        SettingsGroup(isTablet = isTablet) {
            SettingsPageRow(SettingsPage.Account, Res.string.compose_settings_root_account_description, isTablet, onPageClick)
            if (onSwitchProfileClick != null) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_root_switch_profile_title),
                    description = stringResource(Res.string.compose_settings_root_switch_profile_description),
                    icon = Icons.Default.People, isTablet = isTablet, onClick = onSwitchProfileClick,
                )
            }
            if (onWatchPartyClick != null) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.party_title),
                    description = stringResource(Res.string.party_settings_description),
                    icon = Icons.Rounded.Groups, isTablet = isTablet, onClick = onWatchPartyClick,
                )
            }
            val pages = listOf(
                SettingsPage.ContentDiscovery to Res.string.compose_settings_root_content_discovery_description,
                SettingsPage.Integrations to Res.string.compose_settings_root_integrations_description,
                SettingsPage.TraktAuthentication to Res.string.compose_settings_root_tracking_description,
                SettingsPage.Notifications to Res.string.compose_settings_root_notifications_description,
                SettingsPage.About to Res.string.compose_settings_root_about_description,
            )
            for ((page, description) in pages) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsPageRow(page, description, isTablet, onPageClick)
            }
        }
    }
}

@Composable
private fun SettingsPageRow(
    page: SettingsPage,
    description: StringResource?,
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
) {
    SettingsNavigationRow(
        title = stringResource(page.titleRes),
        description = description?.let { stringResource(it) },
        icon = page.icon,
        isTablet = isTablet,
        onClick = { onPageClick(page) },
    )
}
