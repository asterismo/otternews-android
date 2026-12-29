/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.TopicRow
import io.github.asterismo.otternews.news.Fold
import io.github.asterismo.otternews.news.Topic
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicsScreen(vm: MainViewModel, serverId: Long, group: String) {
    val changes by vm.repo.changes.collectAsState()
    val settings by vm.repo.prefs.settings.collectAsState()
    var topics by remember { mutableStateOf<List<TopicRow>?>(null) }
    var row by remember { mutableStateOf(GroupRow(serverId, group, status = "n")) }
    var busy by remember { mutableStateOf(false) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var textHits by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scroll = rememberLazyListState()
    val server = vm.server(serverId)
    val q = query.trim()

    LaunchedEffect(changes) {
        row = vm.repo.group(serverId, group)
        topics = vm.repo.topics(serverId, group)
    }
    fun sync() {
        if (busy || (server == null && !row.isFeed)) return
        busy = true
        vm.launch(onDone = { busy = false }) { vm.repo.syncAny(server, serverId, group) }
    }
    LaunchedEffect(Unit) { if (vm.repo.isStale(serverId, group)) sync() }

    // En el texto de los mensajes, un momento después de dejar de escribir.
    LaunchedEffect(q, changes) {
        textHits = if (q.length < 2) emptySet() else {
            delay(300)
            vm.repo.textHits(serverId, group, q)
        }
    }

    val list = topics
    val fold = Fold.fold(q)
    // Los que se leyeron recién siguen a la vista hasta cambiar el filtro o volver a entrar.
    val keep = remember(settings.unreadOnly) { HashSet<String>() }
    val shown = remember(list, fold, textHits, settings.unreadOnly) {
        list?.filter { t ->
            if (t.unread.isNotEmpty()) keep += t.topic.rootId
            (!settings.unreadOnly || t.topic.rootId in keep) && (fold.isEmpty() || matches(t.topic, fold, textHits))
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(row.title, server?.name, onBack = { vm.pop() }, busy = busy) {
            IconButton(onClick = {
                filtering = !filtering
                if (!filtering) query = ""
            }) {
                Icon(
                    if (filtering) Icons.Filled.Close else Icons.Filled.Search,
                    contentDescription = stringResource(if (filtering) R.string.search_close else R.string.topic_search),
                )
            }
            IconButton(onClick = { sync() }, enabled = !busy) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh))
            }
            OverflowMenu(
                listOfNotNull(
                    R.string.mark_all_read to { vm.markAllRead(serverId, group) },
                    (if (settings.unreadOnly) R.string.show_all else R.string.show_unread) to {
                        vm.repo.prefs.set(settings.copy(unreadOnly = !settings.unreadOnly))
                    },
                    if (row.isFeed || server == null) null else (if (row.whole) R.string.whole_off else R.string.whole_on) to {
                        vm.launch {
                            val now = vm.repo.setWhole(server, group, !row.whole)
                            if (!row.whole) vm.message = vm.text(if (now) R.string.whole_started else R.string.whole_later)
                        }
                    },
                    if (!row.isFeed && !row.subscribed) null else (if (row.notify) R.string.notify_off else R.string.notify_on) to {
                        vm.launch { vm.repo.setNotify(serverId, group, !row.notify) }
                    },
                    if (row.isFeed) null else (if (row.subscribed) R.string.unsubscribe else R.string.subscribe) to {
                        vm.launch { vm.repo.setSubscribed(serverId, group, !row.subscribed) }
                    },
                ),
            )
        }
        if (filtering) SearchBox(query, { query = it }, R.string.topic_search_hint, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PullToRefreshBox(isRefreshing = false, onRefresh = { sync() }, modifier = Modifier.fillMaxSize()) {
                when {
                    shown == null || (list!!.isEmpty() && busy) -> Loading()
                    list.isEmpty() -> EmptyState(stringResource(if (row.isFeed) R.string.feed_empty else R.string.topics_empty))
                    shown.isEmpty() && fold.isNotEmpty() -> EmptyState(stringResource(R.string.topics_no_match, q))
                    shown.isEmpty() -> EmptyState(stringResource(R.string.topics_all_read))
                    else -> LazyColumn(
                        Modifier.fillMaxSize(), state = scroll,
                        contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 88.dp),
                        verticalArrangement = ListSpacing,
                    ) {
                        items(shown, key = { it.topic.rootId }) { t ->
                            TopicCard(
                                t.topic, t.unread.size, detail = null, feed = row.isFeed,
                                onClick = { vm.push(Screen.TopicView(serverId, group, t.topic.rootId, q)) },
                                menu = listOf(
                                    if (t.unread.isNotEmpty()) R.string.mark_read to { vm.launch { vm.repo.mark(serverId, group, t.unread, true) } }
                                    else R.string.mark_unread to {
                                        vm.launch { vm.repo.mark(serverId, group, t.topic.tree.map { it.overview.number }, false) }
                                    },
                                ),
                            )
                        }
                    }
                }
            }
            if (row.postingAllowed && server != null) {
                AddButton(Modifier.align(Alignment.BottomEnd), stringResource(R.string.new_topic)) {
                    vm.compose(serverId, group)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopicCard(t: Topic, unread: Int, detail: String?, onClick: () -> Unit, menu: List<MenuEntry> = emptyList(), feed: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth().clip(CardShape).combinedClickable(
            onLongClickLabel = if (menu.isEmpty()) null else stringResource(R.string.more_options),
            onLongClick = if (menu.isEmpty()) null else { { open = true } },
            onClick = onClick,
        ),
    ) {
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
            val replies = if (feed) null else if (t.replyCount == 0) {
                stringResource(R.string.no_replies)
            } else {
                pluralStringResource(R.plurals.replies, t.replyCount, t.replyCount)
            }
            Text(
                listOfNotNull(detail, t.starter.author, replies, relative(t.lastDate)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        MenuItems(open, { open = false }, menu.map { (label, action) -> stringResource(label) to action })
    }
}

/** El asunto o el autor de algún mensaje, o su texto si está bajado. */
private fun matches(t: Topic, query: String, textHits: Set<String>): Boolean = t.tree.any {
    val o = it.overview
    o.messageId in textHits || query in Fold.fold(o.subject) || query in Fold.fold(o.from)
}

@Composable
fun relative(time: Long): String =
    if (time <= 0) stringResource(R.string.date_unknown)
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
