/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Identity
import io.github.asterismo.otternews.news.PostBuilder
import io.github.asterismo.otternews.news.Replies

@Composable
fun ComposeScreen(vm: MainViewModel, server: Server, group: GroupRow, replyTo: String?) {
    var newsgroups by remember { mutableStateOf(group.name) }
    var subject by remember { mutableStateOf("") }
    var body by remember { mutableStateOf(TextFieldValue("")) }
    var references by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(replyTo != null) }
    var sending by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(replyTo) {
        if (replyTo == null) return@LaunchedEffect
        vm.launch(onDone = { loading = false }) {
            val parent = vm.repo.article(server, server.id, replyTo)
            subject = Replies.subject(parent.subject)
            newsgroups = Replies.newsgroups(parent, group.name).joinToString(",")
            references = Replies.references(parent)
            val quoted = Replies.quote(parent)
            body = TextFieldValue(quoted, selection = TextRange(quoted.length)) // cursor below the quote
        }
    }

    val identityMissing = server.fromEmail.isBlank()

    fun send() {
        val groups = newsgroups.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        when {
            identityMissing -> vm.message = vm.text(R.string.identity_missing)
            groups.isEmpty() -> vm.message = vm.text(R.string.group_missing)
            subject.isBlank() -> vm.message = vm.text(R.string.subject_missing)
            body.text.lines().all { it.isBlank() || it.startsWith(">") } -> vm.message = vm.text(R.string.message_empty)
            else -> {
                val raw = PostBuilder.build(
                    Identity(
                        name = server.fromName.ifBlank { server.username },
                        email = server.fromEmail,
                        signature = server.signature,
                        organization = server.organization,
                    ),
                    newsgroups = groups,
                    subject = subject,
                    body = body.text,
                    references = references,
                )
                sending = true
                vm.launch(onDone = { sending = false }) {
                    vm.repo.post(server, raw)
                    vm.message = vm.text(R.string.posted)
                    vm.pop()
                    vm.repo.syncGroup(server, group.name)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            if (replyTo == null) stringResource(R.string.new_topic) else stringResource(R.string.reply),
            server.name,
            onBack = { if (body.text.isBlank() || loading) vm.pop() else confirmDiscard = true },
            busy = loading || sending,
        ) {
            IconButton(onClick = { send() }, enabled = !loading && !sending) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
            }
        }
        Column(
            Modifier.weight(1f).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (identityMissing) {
                Text(
                    stringResource(R.string.identity_missing),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = newsgroups, onValueChange = { newsgroups = it },
                label = { Text(stringResource(R.string.group_field)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = subject, onValueChange = { subject = it },
                label = { Text(stringResource(R.string.subject)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = body, onValueChange = { body = it },
                label = { Text(stringResource(R.string.message)) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Text(
                stringResource(R.string.compose_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; vm.pop() }) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.keep_writing)) } },
        )
    }
}
