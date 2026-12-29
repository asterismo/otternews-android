/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.FeedRow
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.news.Http
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Agregar un canal: se escribe la dirección, se busca y se confirma. */
class FeedForm(private val vm: MainViewModel) {
    var address by mutableStateOf("")
    var found by mutableStateOf<Http.Probe?>(null)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun search() {
        if (busy || address.isBlank()) return
        busy = true
        error = null
        found = null
        vm.viewModelScope.launch {
            try {
                found = vm.repo.probeFeed(address)
            } catch (e: IOException) {
                error = vm.friendly(e)
            } finally {
                busy = false
            }
        }
    }

    fun add() {
        val p = found ?: return
        vm.launch {
            val f = vm.repo.addFeed(p.url, p.feed.title, p.feed.link)
            vm.pop()
            vm.push(Screen.Topics(GroupRow.FEEDS, f.id))
        }
    }
}

@Composable
fun AddFeedScreen(vm: MainViewModel, form: FeedForm) {
    val pick = rememberOpmlImport(vm) { vm.pop() }
    Column(Modifier.fillMaxSize().imePadding()) {
        AppBar(stringResource(R.string.feed_add), onBack = { vm.pop() }, busy = form.busy)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.address,
                onValueChange = {
                    form.address = it
                    form.found = null
                    form.error = null
                },
                label = { Text(stringResource(R.string.feed_address)) }, singleLine = true, enabled = !form.busy,
                supportingText = { Text(stringResource(R.string.feed_address_note)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { form.search() }),
                modifier = Modifier.fillMaxWidth(),
            )
            form.error?.let { Note(it, bad = true) }
            val p = form.found
            if (p == null) {
                Button(onClick = { form.search() }, enabled = !form.busy && form.address.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.feed_search))
                }
            } else {
                Text(p.feed.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    p.url + "\n" + pluralStringResource(R.plurals.feed_entries, p.feed.items.size, p.feed.items.size),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!p.encrypted) Note(stringResource(R.string.feed_plain), bad = true)
                Button(onClick = { form.add() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (p.encrypted) R.string.add else R.string.feed_add_anyway))
                }
            }
            OutlinedButton(onClick = { pick() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.opml_import)) }
        }
    }
}

/** Elegir un archivo OPML y sumar sus canales. */
@Composable
fun rememberOpmlImport(vm: MainViewModel, onDone: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.launch {
            val data = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: return@launch
            val n = vm.repo.importOpml(data)
            vm.message = if (n == null) vm.text(R.string.opml_bad) else vm.plural(R.plurals.opml_imported, n)
            if (n != null) onDone()
        }
    }
    return { pick.launch(arrayOf("*/*")) }
}

@Composable
fun rememberOpmlExport(vm: MainViewModel): () -> Unit {
    val context = LocalContext.current
    val title = stringResource(R.string.feeds)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri != null) vm.launch {
            val data = vm.repo.exportOpml(title)
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(data) } }
            vm.message = vm.text(R.string.saved)
        }
    }
    return { save.launch("otternews.opml") }
}

/** Los canales en el inicio, debajo de los servidores. */
@Composable
fun FeedsCard(vm: MainViewModel, feeds: List<Pair<FeedRow, GroupRow>>) {
    val errors by vm.repo.feedErrors.collectAsState()
    val import = rememberOpmlImport(vm)
    val export = rememberOpmlExport(vm)
    var renaming by remember { mutableStateOf<FeedRow?>(null) }
    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.feeds), Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.titleMedium)
            OverflowMenu(
                listOf(
                    R.string.refresh to { vm.repo.refreshFeeds() },
                    R.string.opml_import to import,
                    R.string.opml_export to export,
                ),
            )
        }
        for ((f, row) in feeds) {
            GroupLine(
                f.title, errors[f.id]?.let { vm.friendly(it) } ?: if (f.encrypted) "" else stringResource(R.string.feed_plain_short), row.unread,
                { vm.push(Screen.Topics(GroupRow.FEEDS, f.id)) },
                buildList<MenuEntry> {
                    add(R.string.mark_all_read to { vm.markAllRead(GroupRow.FEEDS, f.id) })
                    if (f.site.isNotEmpty()) add(R.string.feed_site to { vm.open(f.site) })
                    add(R.string.rename to { renaming = f })
                    add(R.string.delete to {
                        vm.ask = Ask(vm.text(R.string.feed_delete_title, f.title), null, R.string.delete) { vm.launch { vm.repo.deleteFeed(f) } }
                    })
                },
                bad = f.id in errors,
            )
        }
    }
    renaming?.let { f ->
        var name by remember(f) { mutableStateOf(f.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, supportingText = { Text(stringResource(R.string.rename_note)) })
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renaming = null
                        vm.launch {
                            vm.repo.renameFeed(f, name)
                            if (name.isBlank()) vm.repo.syncFeed(f.id)
                        }
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
