/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.CheckWorker
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.HomeServer
import io.github.asterismo.otternews.data.SyncState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel) {
    val states by vm.repo.states.collectAsState()
    val list = vm.home
    var adding by remember { mutableStateOf(false) }
    val busy = states.values.any { it is SyncState.Syncing }

    // Una sola vez, cuando ya hay algo de qué avisar.
    val context = LocalContext.current
    val settings by vm.repo.prefs.settings.collectAsState()
    val request = rememberNotificationRequest()
    val something = vm.feeds.isNotEmpty() || list.orEmpty().any { it.groups.isNotEmpty() }
    LaunchedEffect(something) {
        if (!something || settings.asked || !settings.check) return@LaunchedEffect
        vm.repo.prefs.set(settings.copy(asked = true))
        if (!CheckWorker.allowed(context)) request()
    }

    // Lo que se agrega arriba de lo que se está viendo queda fuera de la pantalla: hay que subir.
    val scroll = rememberLazyListState()
    val asking = vm.support.asking && vm.support.url.isNotEmpty()
    LaunchedEffect(asking) { if (asking && scroll.firstVisibleItemIndex <= 1) scroll.scrollToItem(0) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AppBar(title = stringResource(R.string.app_name), busy = busy) {
                if (!list.isNullOrEmpty() || vm.feeds.isNotEmpty()) {
                    IconButton(onClick = { vm.push(Screen.Search) }) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search_all))
                    }
                    IconButton(onClick = { vm.repo.refreshAll() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh))
                    }
                }
                OverflowMenu(
                    listOfNotNull<MenuEntry>(
                        R.string.drafts to { vm.push(Screen.Drafts) },
                        R.string.backup to { vm.push(Screen.Backup(BackupForm(vm))) },
                        R.string.preferences to { vm.push(Screen.Preferences) },
                        R.string.log to { vm.push(Screen.Log) },
                        if (vm.support.url.isEmpty()) null else R.string.support to { vm.openSupport() },
                        R.string.about to { vm.push(Screen.About) },
                    ),
                )
            }
            when {
                list == null -> Loading()
                list.isEmpty() && vm.feeds.isEmpty() -> Welcome(vm)
                else -> PullToRefreshBox(isRefreshing = false, onRefresh = { vm.repo.refreshAll() }, modifier = Modifier.fillMaxSize()) {
                    // Lugar abajo para que el botón no tape el último grupo.
                    LazyColumn(
                        Modifier.fillMaxSize(), state = scroll,
                        contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 88.dp), verticalArrangement = ListSpacing,
                    ) {
                        if (asking) item(key = "support") { SupportCard(vm) }
                        items(list, key = { it.server.id }) { ServerCard(vm, it, states[it.server.id]) }
                        if (vm.feeds.isNotEmpty()) item(key = "feeds") { FeedsCard(vm, vm.feeds) }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd)) {
            AddButton(description = stringResource(R.string.add)) { adding = true }
            MenuItems(
                adding, { adding = false },
                buildList<Pair<String, () -> Unit>> {
                    for (h in list.orEmpty()) {
                        if (h.server.security == null) continue
                        val label = if (list!!.size == 1) stringResource(R.string.group_add) else stringResource(R.string.group_add_from, h.server.name)
                        add(label to { vm.push(Screen.Groups(h.server.id)) })
                    }
                    add(stringResource(R.string.feed_add) to { vm.push(Screen.AddFeed(FeedForm(vm))) })
                    add(stringResource(R.string.server_add) to { vm.editServer(null) })
                },
            )
        }
    }
}

/** La primera vez: leer ya, sin cuenta. */
@Composable
private fun Welcome(vm: MainViewModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.welcome_text), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { vm.readTildeClub() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.welcome_read)) }
        OutlinedButton(onClick = { vm.editServer(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.welcome_other)) }
    }
}

@Composable
private fun ServerCard(vm: MainViewModel, h: HomeServer, state: SyncState?) {
    val s = h.server
    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 14.dp, top = 8.dp, bottom = 8.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.name != s.host) {
                    Text(s.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            OverflowMenu(
                buildList<MenuEntry> {
                    if (s.security != null) {
                        add(R.string.refresh to { vm.repo.refresh(s) })
                        add(R.string.server_groups to { vm.push(Screen.Groups(s.id)) })
                    }
                    add(R.string.server_edit to { vm.editServer(s) })
                    add(R.string.server_delete to { vm.askDeleteServer(s) })
                },
            )
        }
        val problem = if (s.security == null) stringResource(R.string.server_unencrypted) else (state as? SyncState.Failed)?.let { vm.friendly(it.error) }
        if (problem != null) {
            Text(
                problem, Modifier.fillMaxWidth().clickable { vm.editServer(s) }.padding(horizontal = 14.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
        }
        if (h.groups.isEmpty() && s.security != null) {
            TextButton(onClick = { vm.push(Screen.Groups(s.id)) }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.groups_choose)) }
        }
        for (g in h.groups) {
            GroupLine(
                g.name, g.description, g.unread, { vm.push(Screen.Topics(g.serverId, g.name)) },
                listOf(
                    R.string.mark_all_read to { vm.markAllRead(g.serverId, g.name) },
                    R.string.unsubscribe to { vm.unsubscribe(g) },
                ),
            )
        }
    }
}

/** Un grupo o un canal en el inicio. Con un toque largo, lo que se puede hacer. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupLine(title: String, detail: String, unread: Int, onClick: () -> Unit, menu: List<MenuEntry>, bad: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClickLabel = stringResource(R.string.more_options), onLongClick = { open = true }, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 14.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = if (unread > 0) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) {
                Text(
                    detail, style = MaterialTheme.typography.bodySmall,
                    color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (bad) 3 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CountBadge(unread, Modifier.padding(start = 8.dp))
        MenuItems(open, { open = false }, menu.map { (label, action) -> stringResource(label) to action })
    }
}
