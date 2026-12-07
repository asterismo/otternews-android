/*
 * TildeNews — Usenet for the tildeverse
 * Copyright (C) 2026 Santiago Roland
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.tildenews.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.tildenews.data.GroupRow
import io.github.asterismo.tildenews.data.Server
import io.github.asterismo.tildenews.nntp.Topic
import kotlinx.coroutines.delay

@Composable
fun TopicsScreen(vm: MainViewModel, server: Server, group: GroupRow) {
    var topics by remember { mutableStateOf<List<Topic>?>(null) }
    var read by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var bodyHits by remember { mutableStateOf<Set<String>>(emptySet()) }
    val q = query.trim()

    // Search the text of downloaded articles too, a moment after the user stops typing.
    LaunchedEffect(q) {
        if (q.length < 2) {
            bodyHits = emptySet()
        } else {
            delay(300)
            bodyHits = runCatching { vm.repo.searchBodies(server, q) }.getOrDefault(emptySet())
        }
    }

    suspend fun reload() {
        topics = vm.repo.topics(server, group.name)
        read = vm.repo.readIds(server)
    }

    fun sync() {
        busy = true
        vm.launch(onDone = { busy = false }) {
            vm.repo.syncGroup(server, group.name)
            vm.markSynced(server, group.name)
            reload()
        }
    }

    LaunchedEffect(group.name) {
        vm.launch {
            reload() // cache first, so the list appears at once
            if (vm.needsSync(server, group.name)) sync()
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(group.name, server.name, onBack = { vm.pop() }, busy = busy) {
            IconButton(onClick = {
                searching = !searching
                if (!searching) query = ""
            }) {
                Icon(
                    if (searching) Icons.Filled.Close else Icons.Filled.Search,
                    contentDescription = if (searching) "Cerrar búsqueda" else "Buscar temas",
                )
            }
            IconButton(onClick = {
                val ids = topics.orEmpty().flatMap { it.messageIds }
                vm.launch {
                    vm.repo.markRead(server, ids)
                    read = vm.repo.readIds(server)
                }
            }) {
                Icon(Icons.Filled.Done, contentDescription = "Marcar todo como leído")
            }
            IconButton(onClick = { sync() }, enabled = !busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Buscar mensajes nuevos")
            }
        }
        if (searching) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Asunto, autor o texto") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = topics?.let { all -> if (q.isEmpty()) all else all.filter { matches(it, q, bodyHits) } }
            when {
                list == null -> Loading()
                list.isEmpty() && q.isNotEmpty() -> EmptyState(
                    "Ningún tema coincide con «$q».\n\nEl texto se busca solo en los mensajes ya abiertos."
                )
                list.isEmpty() && !busy -> EmptyState("No hay mensajes en este grupo todavía.")
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 88.dp),
                    verticalArrangement = ListSpacing,
                ) {
                    items(list, key = { it.rootId }) { t ->
                        val unread = t.messageIds.count { it !in read }
                        TopicCard(t, unread) { vm.push(Screen.TopicView(server, group, t)) }
                    }
                }
            }
            if (group.postingAllowed) {
                AddButton(Modifier.align(Alignment.BottomEnd), "Nuevo tema") {
                    vm.push(Screen.Compose(server, group, replyTo = null))
                }
            }
        }
    }
}

@Composable
private fun TopicCard(t: Topic, unread: Int, onClick: () -> Unit) {
    ClickCard(onClick = onClick) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.subject,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                CountBadge(unread, Modifier.padding(start = 8.dp))
            }
            val replies = when (t.replyCount) {
                0 -> "sin respuestas"
                1 -> "1 respuesta"
                else -> "${t.replyCount} respuestas"
            }
            Text(
                "${t.starter.author} · $replies · ${relative(t.lastDate)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** A topic matches if any of its posts has the words in its subject or author, or in its downloaded text. */
private fun matches(t: Topic, query: String, bodyHits: Set<String>): Boolean {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (t.messageIds.any { it in bodyHits }) return true
    val haystack = buildString {
        append(t.subject.lowercase()).append('\n')
        t.tree.forEach { append(it.overview.author.lowercase()).append('\n').append(it.overview.subject.lowercase()).append('\n') }
    }
    return words.all { it in haystack }
}

fun relative(time: Long): String =
    if (time <= 0) "fecha desconocida"
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
