/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.Server

@Composable
fun GroupsScreen(vm: MainViewModel, server: Server) {
    var tab by remember { mutableIntStateOf(0) }
    var subscribed by remember { mutableStateOf<List<GroupRow>?>(null) }
    var all by remember { mutableStateOf<List<GroupRow>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    suspend fun reload() {
        subscribed = vm.repo.groups(server, subscribedOnly = true)
        all = vm.repo.groups(server, subscribedOnly = false)
    }

    fun refresh() {
        busy = true
        vm.launch(onDone = { busy = false }) {
            if (tab == 1 || !vm.repo.hasGroupList(server)) vm.repo.refreshGroupList(server)
            vm.repo.syncSubscribed(server)
            subscribed?.forEach { vm.markSynced(server, it.name) }
            reload()
        }
    }

    LaunchedEffect(server.id) {
        busy = true
        vm.launch(onDone = { busy = false }) {
            reload() // cached data first
            if (!vm.repo.hasGroupList(server)) {
                vm.repo.refreshGroupList(server)
                reload()
            }
            val subs = subscribed.orEmpty()
            if (subs.isEmpty()) {
                tab = 1
            } else if (subs.any { vm.needsSync(server, it.name) }) {
                vm.repo.syncSubscribed(server) // fetch new headers to show unread counts
                subs.forEach { vm.markSynced(server, it.name) }
                reload()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(server.name, stringResource(R.string.groups), onBack = { vm.pop() }, busy = busy) {
            IconButton(onClick = { refresh() }, enabled = !busy) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh))
            }
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.groups_subscribed)) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.groups_all, all.size)) })
        }

        val open: (GroupRow) -> Unit = { g -> vm.push(Screen.Topics(server, g)) }
        val toggle: (GroupRow, Boolean) -> Unit = { g, on ->
            vm.launch {
                vm.repo.setSubscribed(server, g.name, on)
                reload()
            }
        }

        if (tab == 0) {
            val list = subscribed
            when {
                list == null -> Loading()
                list.isEmpty() -> EmptyState(stringResource(R.string.groups_none))
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(list, key = { it.name }) { g -> GroupLine(g, showCheckbox = false, onOpen = open, onToggle = toggle) }
                }
            }
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.group_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            val q = query.trim().lowercase()
            val filtered = if (q.isEmpty()) all else all.filter { q in it.name.lowercase() || q in it.description.lowercase() }
            if (filtered.isEmpty() && !busy) {
                EmptyState(if (all.isEmpty()) stringResource(R.string.groups_empty) else stringResource(R.string.groups_no_match))
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(filtered, key = { it.name }) { g -> GroupLine(g, showCheckbox = true, onOpen = open, onToggle = toggle) }
                }
            }
        }
    }
}

@Composable
private fun GroupLine(
    g: GroupRow,
    showCheckbox: Boolean,
    onOpen: (GroupRow) -> Unit,
    onToggle: (GroupRow, Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(g) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                g.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (g.unread > 0) FontWeight.SemiBold else FontWeight.Normal,
            )
            val info = buildList {
                if (g.description.isNotBlank()) add(g.description)
                if (!g.postingAllowed) add(stringResource(R.string.read_only))
            }.joinToString(" · ")
            if (info.isNotEmpty()) {
                Text(
                    info,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CountBadge(g.unread, Modifier.padding(start = 8.dp))
        if (showCheckbox) Checkbox(checked = g.subscribed, onCheckedChange = { onToggle(g, it) })
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}
