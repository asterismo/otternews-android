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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.news.Fold
import kotlinx.coroutines.launch

/** Todos los grupos de un servidor, para suscribirse o mirar. */
@Composable
fun GroupsScreen(vm: MainViewModel, serverId: Long) {
    val changes by vm.repo.changes.collectAsState()
    var all by remember { mutableStateOf<List<GroupRow>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val server = vm.server(serverId)

    fun refresh() {
        if (busy || server == null) return
        busy = true
        vm.launch(onDone = { busy = false }) { vm.repo.refreshGroupList(server) }
    }
    LaunchedEffect(changes) { all = vm.repo.groupList(serverId) }
    LaunchedEffect(Unit) { if (vm.repo.groupList(serverId).isEmpty()) refresh() }

    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.groups), server?.name, onBack = { vm.pop() }, busy = busy) {
            IconButton(onClick = { refresh() }, enabled = !busy) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.groups_refresh))
            }
        }
        SearchBox(query, { query = it }, R.string.group_search, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp))
        val q = Fold.fold(query.trim())
        val list = all
        val shown = remember(list, q) { list.orEmpty().filter { q.isEmpty() || q in Fold.fold(it.name) || q in Fold.fold(it.description) } }
        when {
            list == null || (list.isEmpty() && busy) -> Loading()
            list.isEmpty() -> EmptyState(stringResource(R.string.groups_empty))
            shown.isEmpty() -> EmptyState(stringResource(R.string.groups_no_match))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(shown, key = { it.name }) { g ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.push(Screen.Topics(serverId, g.name)) }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(g.name, style = MaterialTheme.typography.bodyLarge)
                            val info = listOfNotNull(
                                g.description.ifBlank { null },
                                if (g.moderated) stringResource(R.string.moderated) else if (!g.postingAllowed) stringResource(R.string.read_only) else null,
                            ).joinToString(" · ")
                            if (info.isNotEmpty()) {
                                Text(
                                    info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        val label = stringResource(R.string.subscribe_to, g.name)
                        Checkbox(
                            checked = g.subscribed,
                            onCheckedChange = { on ->
                                vm.launch {
                                    vm.repo.setSubscribed(serverId, g.name, on)
                                    if (on && server != null) vm.repo.syncGroup(server, g.name)
                                }
                            },
                            modifier = Modifier.semantics { contentDescription = label },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SearchBox(value: String, onChange: (String) -> Unit, hint: Int, modifier: Modifier = Modifier, onSearch: (() -> Unit)? = null) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        placeholder = { Text(stringResource(hint)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (value.isEmpty()) null else {
            { IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear)) } }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() ?: defaultKeyboardAction(ImeAction.Done) }),
        modifier = modifier.fillMaxWidth(),
    )
}
