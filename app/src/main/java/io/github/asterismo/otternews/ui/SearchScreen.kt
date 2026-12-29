/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.SearchField

/** Buscar en todos los grupos suscriptos, en lo que ya está bajado. */
@Composable
fun SearchScreen(vm: MainViewModel) {
    val s = vm.search
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val p = s.progress
    LaunchedEffect(Unit) { if (s.progress == null) focus.requestFocus() }

    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.search_all), onBack = { vm.pop() }, busy = p != null && !p.done)
        SearchBox(
            s.query, { s.query = it }, R.string.search_all_hint,
            Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp).focusRequester(focus),
            onSearch = {
                keyboard?.hide()
                s.start()
            },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((f, label) in listOf(
                SearchField.TEXT to R.string.search_text, SearchField.SUBJECT to R.string.subject, SearchField.AUTHOR to R.string.search_author,
            )) {
                FilterChip(selected = s.field == f, onClick = { s.choose(f) }, label = { Text(stringResource(label)) })
            }
        }
        when {
            p == null -> EmptyState(stringResource(R.string.search_all_note))
            p.done && p.hits.isEmpty() -> EmptyState(stringResource(R.string.search_nothing))
            else -> {
                Text(
                    if (p.done) pluralStringResource(R.plurals.search_found, p.hits.size, p.hits.size) else stringResource(R.string.searching, p.searched, p.total),
                    Modifier.padding(horizontal = 14.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp), verticalArrangement = ListSpacing,
                ) {
                    items(p.hits, key = { "${it.group.serverId}/${it.group.name}/${it.topic.rootId}" }) { h ->
                        TopicCard(h.topic, 0, h.group.title, feed = h.group.isFeed, onClick = {
                            vm.push(Screen.TopicView(h.group.serverId, h.group.name, h.topic.rootId, if (s.field == SearchField.TEXT) s.query.trim() else ""))
                        })
                    }
                }
            }
        }
    }
}
