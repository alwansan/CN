package com.nuvio.app.features.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.deeplink.AppDeepLinkRepository
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.localaccount.*
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal val SettingsPage.accountList get() = when (this) {
    SettingsPage.LocalNotifications -> AccountList.Notifications
    SettingsPage.LocalSubscriptions -> AccountList.Subscriptions
    SettingsPage.LocalFavorites -> AccountList.Favorites
    SettingsPage.LocalLater -> AccountList.Later
    SettingsPage.LocalWatched -> AccountList.Watched
    else -> null
}

@Composable
internal expect fun CinemanaAccountAvatar(version: Long, modifier: Modifier)

@Composable
internal expect fun CinemanaAvatarSettings(isTablet: Boolean)

@Composable
internal expect fun rememberCinemanaReleaseAlertsPermission(): () -> Unit

internal expect fun cinemanaReleaseElapsed(date: String): String?
internal expect fun cinemanaAccountDate(epochMs: Long): String?

internal fun LazyListScope.cinemanaAccountContent(isTablet: Boolean) {
    item {
        val account by CinemanaAccount.changes.collectAsState()
        SettingsGroup(isTablet = isTablet) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CinemanaAccountAvatar(account.avatarVersion, Modifier.size(if (isTablet) 92.dp else 72.dp))
                Text(
                    account.name.ifBlank { stringResource(Res.string.cn_account_default_name) },
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            OutlinedTextField(
                value = account.name,
                onValueChange = CinemanaAccount::setName,
                label = { Text(stringResource(Res.string.cn_account_name)) },
                placeholder = { Text(stringResource(Res.string.cn_account_default_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            CinemanaAvatarSettings(isTablet)
        }
    }
    item { LocalAccountFilesSettings(isTablet) }
}

@Composable
internal fun CinemanaAccountListSettingsButton(list: AccountList) {
    var open by remember(list) { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Rounded.Settings, stringResource(Res.string.cn_account_list_settings),
            tint = MaterialTheme.nuvio.colors.textPrimary)
    }
    if (open) CinemanaAccountListSettings(list) { open = false }
}

@Composable
internal fun CinemanaAccountListToolbar(list: AccountList) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        CinemanaAccountListSettingsButton(list)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CinemanaAccountListSettings(list: AccountList, close: () -> Unit) {
    val account by CinemanaAccount.changes.collectAsState()
    val settings = account.options(list)
    val isNotifications = list == AccountList.Notifications
    val requestPermission = rememberCinemanaReleaseAlertsPermission()
    val sortOptions = buildList {
        add(AccountSort.Newest to Res.string.cn_account_newest)
        add(AccountSort.Oldest to Res.string.cn_account_oldest)
        add(AccountSort.Title to Res.string.cn_account_title)
        if (isNotifications) {
            add(AccountSort.Release to Res.string.cn_account_release)
            add(AccountSort.Subscription to Res.string.cn_account_subscription_date)
            add(AccountSort.Viewed to Res.string.cn_account_viewed)
        }
    }
    val colors = MaterialTheme.nuvio.colors
    NuvioModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Text(stringResource(Res.string.cn_account_list_settings), Modifier.padding(16.dp),
                    style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                SettingsChipRow(stringResource(Res.string.cn_account_sort), "", false) {
                    sortOptions.forEach { (sort, label) ->
                        Chip(stringResource(label), settings.sort == sort, onClick = {
                            CinemanaAccount.settings(list) { it.copy(sort = sort) }
                        })
                    }
                }
                AccountToggle(stringResource(Res.string.cn_account_show_image), settings.showImage) { show ->
                    CinemanaAccount.settings(list) { it.copy(showImage = show) }
                }
                AccountToggle(stringResource(Res.string.cn_account_show_date), settings.showDate) { show ->
                    CinemanaAccount.settings(list) { it.copy(showDate = show) }
                }
                AccountToggle(stringResource(Res.string.cn_account_show_episode), settings.showEpisode) { show ->
                    CinemanaAccount.settings(list) { it.copy(showEpisode = show) }
                }
                AccountToggle(stringResource(Res.string.cn_account_delete_without_asking), !settings.confirmDeletion) { skip ->
                    CinemanaAccount.settings(list) { it.copy(confirmDeletion = !skip) }
                }
                if (isNotifications) {
                    SettingsSliderRow(
                        title = stringResource(Res.string.cn_account_check_interval),
                        value = settings.checkIntervalMinutes,
                        valueText = { minutes -> stringResource(Res.string.cn_account_check_minutes, minutes) },
                        valueRange = 0..120, step = 1, isTablet = false,
                        onValueChange = { minutes ->
                            CinemanaAccount.settings(list) { it.copy(checkIntervalMinutes = minutes) }
                        },
                    )
                    Text(stringResource(Res.string.cn_account_check_interval_hint), Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    AccountToggle(stringResource(Res.string.cn_account_show_elapsed), settings.showElapsed) { show ->
                        CinemanaAccount.settings(list) { it.copy(showElapsed = show) }
                    }
                    AccountToggle(stringResource(Res.string.cn_account_show_received), settings.showReceived) { show ->
                        CinemanaAccount.settings(list) { it.copy(showReceived = show) }
                    }
                    AccountToggle(stringResource(Res.string.cn_account_send_alerts), settings.sendAlerts) { enabled ->
                        CinemanaAccount.settings(list) { it.copy(sendAlerts = enabled) }
                        if (enabled) requestPermission()
                    }
                }
                if (isNotifications || list == AccountList.Watched) {
                    val limitLabel = if (isNotifications) Res.string.cn_account_notification_limit else Res.string.cn_account_watched_limit
                    SettingsChipRow(stringResource(limitLabel), "", false) {
                        listOf(100, 250, 500, 0).forEach { limit ->
                            Chip(
                                if (limit == 0) stringResource(Res.string.cn_account_unlimited) else limit.toString(),
                                settings.notificationLimit == limit,
                                onClick = { CinemanaAccount.settings(list) { it.copy(notificationLimit = limit) } },
                            )
                        }
                    }
                }
        }
    }
}

@Composable
private fun AccountToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsSwitchRow(title = label, description = null, checked = checked, isTablet = false, onCheckedChange = onChange)
}

internal fun LazyListScope.cinemanaAccountListContent(
    list: AccountList,
    account: CinemanaAccountState,
    itemModifier: Modifier = Modifier,
) {
    val rows = account.ordered(list)
    if (rows.isEmpty()) item {
        Text(stringResource(Res.string.cn_account_empty), Modifier.padding(16.dp), color = MaterialTheme.nuvio.colors.textSecondary)
    }
    items(rows, key = AccountEntry::key) { entry ->
        CinemanaAccountListRow(list, entry, account.options(list), Modifier.animateItem().then(itemModifier))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CinemanaAccountListRow(list: AccountList, entry: AccountEntry, settings: AccountListSettings, modifier: Modifier) {
    var ask by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    fun remove() {
        if (settings.confirmDeletion) ask = true else CinemanaAccount.remove(list, entry)
    }
    val swipe = rememberSwipeToDismissBoxState()
    val colors = MaterialTheme.nuvio.colors
    val direction = swipe.dismissDirection
    val reveal by animateColorAsState(
        if (direction == SwipeToDismissBoxValue.Settled) colors.surfaceCard else colors.danger,
        label = "dismissBackground",
    )
    LaunchedEffect(swipe.settledValue) {
        if (swipe.settledValue != SwipeToDismissBoxValue.Settled) {
            remove()
            swipe.reset()
        }
    }
    SwipeToDismissBox(
        state = swipe,
        modifier = modifier.clip(MaterialTheme.shapes.medium),
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(reveal).padding(horizontal = 24.dp),
                contentAlignment = if (direction == SwipeToDismissBoxValue.EndToStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (direction != SwipeToDismissBoxValue.Settled) {
                    Icon(Icons.Rounded.Delete, stringResource(Res.string.cn_account_delete),
                        tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        },
    ) {
        Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceCard, contentColor = colors.textPrimary) {
            Row(
                Modifier.fillMaxWidth().combinedClickable(
                    onClick = {
                        val episodeId = entry.videoId.takeUnless { list == AccountList.Favorites || list == AccountList.Subscriptions }
                        if (list == AccountList.Notifications) CinemanaAccount.viewed(entry)
                        AppDeepLinkRepository.openDetails(
                            entry.type, entry.id, episodeId, entry.season.takeIf { episodeId != null },
                            entry.episode.takeIf { episodeId != null },
                        )
                    },
                    onLongClick = { menu = true },
                ).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (settings.showImage && entry.artwork != null) {
                    AsyncImage(
                        model = entry.artwork, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 72.dp, height = 86.dp).clip(MaterialTheme.shapes.small),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    if (settings.showEpisode) {
                        val code = entry.episode?.let { episode ->
                            entry.season?.let { stringResource(Res.string.compose_player_episode_code_full, it, episode) }
                                ?: stringResource(Res.string.compose_player_episode_code_episode_only, episode)
                        }
                        val info = listOfNotNull(code, entry.episodeTitle?.takeUnless { it == entry.title }).joinToString(" · ")
                        if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                    val date = if (list == AccountList.Notifications) entry.released?.take(10) else cinemanaAccountDate(entry.added)
                    val dateLabel = listOfNotNull(
                        date?.takeIf { settings.showDate },
                        entry.released?.takeIf { settings.showElapsed && list == AccountList.Notifications }?.let(::cinemanaReleaseElapsed),
                        cinemanaAccountDate(entry.added)?.takeIf { list == AccountList.Notifications && settings.showReceived },
                    ).joinToString(" · ")
                    if (dateLabel.isNotBlank()) Text(dateLabel, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.cn_account_delete)) }, onClick = {
                            menu = false
                            remove()
                        })
                    }
                }
            }
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(Res.string.cn_account_delete)) },
        text = { Text(entry.title) },
        confirmButton = { TextButton(onClick = {
            ask = false
            CinemanaAccount.remove(list, entry)
        }) { Text(stringResource(Res.string.cn_account_delete)) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
