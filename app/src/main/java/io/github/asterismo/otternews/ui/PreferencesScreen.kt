/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.Settings

@Composable
fun PreferencesScreen(vm: MainViewModel) {
    val s by vm.repo.prefs.settings.collectAsState()
    fun set(n: Settings) = vm.repo.prefs.set(n)
    Column(Modifier.fillMaxSize()) {
        AppBar(title = stringResource(R.string.preferences), onBack = { vm.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Heading(R.string.pref_reading)
            Toggle(s.tree, { set(s.copy(tree = it)) }, R.string.pref_tree)
            Toggle(s.unreadOnly, { set(s.copy(unreadOnly = it)) }, R.string.pref_unread_only)
            Toggle(s.expandQuotes, { set(s.copy(expandQuotes = it)) }, R.string.pref_expand_quotes)
            Toggle(s.mono, { set(s.copy(mono = it)) }, R.string.pref_mono)
            Heading(R.string.pref_writing)
            Toggle(s.wrap, { set(s.copy(wrap = it)) }, R.string.pref_wrap)
            Heading(R.string.pref_download)
            Choice(R.string.pref_initial, listOf(100, 300, 1000, 5000), s.initialArticles, { it.toString() }) { set(s.copy(initialArticles = it)) }
            val never = stringResource(R.string.never)
            Choice(R.string.pref_cache_days, listOf(30, 90, 365, 0), s.cacheDays, { if (it == 0) never else it.toString() }) { set(s.copy(cacheDays = it)) }
        }
    }
}

@Composable
fun Heading(label: Int) = Text(
    stringResource(label), style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
)

@Composable
fun Toggle(value: Boolean, onChange: (Boolean) -> Unit, label: Int, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun Choice(label: Int, options: List<Int>, value: Int, name: (Int) -> String, onChoose: (Int) -> Unit) {
    Text(stringResource(label), Modifier.padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Un valor que vino de un respaldo también se ve.
        for (o in if (value in options) options else listOf(value) + options) {
            FilterChip(selected = o == value, onClick = { onChoose(o) }, label = { Text(name(o)) })
        }
    }
}
