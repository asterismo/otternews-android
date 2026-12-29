/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.Draft
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Identity
import io.github.asterismo.otternews.news.NntpException
import io.github.asterismo.otternews.news.PostBuilder
import io.github.asterismo.otternews.news.Posting
import io.github.asterismo.otternews.news.Replies
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Lo que se está escribiendo. Vive fuera de la pantalla: girar el teléfono no lo borra, y se guarda solo. */
class ComposeForm(private val vm: MainViewModel, val server: Server, val group: GroupRow, val replyTo: String) {
    var newsgroups by mutableStateOf(group.name)
    var followupTo by mutableStateOf("")
    var subject by mutableStateOf("")
    var body by mutableStateOf(TextFieldValue(""))
    var loading by mutableStateOf(true)
        private set
    var sending by mutableStateOf(false)
        private set

    /** Un aviso sobre el grupo o sobre lo que pidió el autor. */
    var note by mutableStateOf<String?>(null)
        private set
    val identityMissing = '@' !in server.fromEmail

    private var references: List<String> = emptyList()
    private var attempted: String? = null
    private var saved: Draft? = null
    private var gone = false

    init {
        vm.launch(onDone = {
            loading = false
            if (saved == null) saved = draft()
        }) { load() }
        vm.viewModelScope.launch {
            snapshotFlow { draft() }.collectLatest {
                delay(700)
                save()
            }
        }
    }

    private suspend fun load() {
        val old = vm.repo.draft(server.id, group.name, replyTo)
        var poster = false
        if (old != null) {
            newsgroups = old.newsgroups
            followupTo = old.followupTo
            subject = old.subject
            body = TextFieldValue(old.body, TextRange(old.body.length))
            references = old.references
            attempted = old.attempted
            saved = old
        } else if (replyTo.isNotEmpty()) {
            val parent = vm.repo.article(server, server.id, replyTo)
            subject = Replies.subject(parent.subject)
            newsgroups = Replies.newsgroups(parent, group.name).joinToString(", ")
            references = Replies.references(parent)
            poster = parent.followupTo.any { it.equals("poster", ignoreCase = true) }
            val quoted = Replies.quote(parent)
            body = TextFieldValue(quoted, TextRange(quoted.length)) // el cursor, debajo de la cita
        }
        val to = Posting.groups(newsgroups).firstOrNull()?.let { vm.repo.group(server.id, it) } ?: group
        note = when {
            poster -> vm.text(R.string.note_poster)
            to.moderated -> vm.text(R.string.note_moderated)
            !to.postingAllowed -> vm.text(R.string.note_read_only)
            else -> null
        }
    }

    private fun draft() = Draft(server.id, group.name, replyTo, newsgroups, followupTo, subject, body.text, references, attempted)

    private suspend fun save() {
        val d = draft()
        if (gone || loading || sending || d == saved?.copy(updated = 0)) return
        // Un tema nuevo que quedó vacío no es un borrador.
        if (replyTo.isEmpty() && d.body.isBlank() && d.subject.isBlank()) vm.repo.deleteDraft(d) else vm.repo.saveDraft(d)
        saved = d
    }

    fun keep() {
        vm.repo.scope.launch { save() }
    }

    /** Al salir queda en los borradores, si se llegó a escribir algo. */
    fun leave() {
        vm.viewModelScope.launch { save() }
        vm.pop()
    }

    fun askDiscard() {
        vm.ask = Ask(vm.text(R.string.discard_title), null, R.string.discard) {
            gone = true
            vm.viewModelScope.launch { vm.repo.deleteDraft(draft()) }
            vm.pop()
        }
    }

    fun send() {
        val groups = Posting.groups(newsgroups)
        when {
            identityMissing -> vm.message = vm.text(R.string.identity_missing)
            groups.isEmpty() -> vm.message = vm.text(R.string.group_missing)
            subject.isBlank() -> vm.message = vm.text(R.string.subject_missing)
            !Posting.hasOwnText(body.text) -> vm.message = vm.text(R.string.message_empty)
            groups.size > 1 && followupTo.isBlank() ->
                vm.ask = Ask(vm.text(R.string.crosspost_title), vm.text(R.string.crosspost_text), R.string.crosspost_ok) { post(groups) }
            else -> post(groups)
        }
    }

    private fun post(groups: List<String>) {
        if (sending) return
        sending = true
        val retry = attempted != null
        val id = attempted ?: Posting.messageId(server.fromEmail)
        attempted = id
        val d = draft()
        val raw = PostBuilder.build(
            Identity(server.fromName.ifBlank { server.username }, server.fromEmail, server.signature, server.organization),
            newsgroups = groups,
            subject = subject,
            body = if (vm.repo.prefs.now.wrap) Posting.wrap(body.text) else body.text,
            references = references,
            followupTo = Posting.groups(followupTo),
            messageId = id,
        )
        vm.launch(onDone = { sending = false }) {
            // Con el Message-ID guardado, si la app se cierra en el medio el próximo intento no publica dos veces.
            vm.repo.saveDraft(d)
            saved = d
            try {
                vm.repo.post(server, raw, id, retry)
            } catch (e: NntpException) {
                attempted = null // el servidor lo rechazó: no llegó
                throw e
            }
            gone = true
            vm.repo.deleteDraft(d)
            vm.message = vm.text(R.string.posted)
            if ((vm.stack.last().screen as? Screen.Compose)?.form === this@ComposeForm) vm.pop()
            vm.repo.syncGroup(server, group.name)
        }
    }
}

@Composable
fun ComposeScreen(vm: MainViewModel, form: ComposeForm) {
    val settings by vm.repo.prefs.settings.collectAsState()
    BackHandler { form.leave() }
    val on = !form.loading && !form.sending

    Column(Modifier.fillMaxSize()) {
        AppBar(
            stringResource(if (form.replyTo.isEmpty()) R.string.new_topic else R.string.reply),
            form.server.name, onBack = { form.leave() }, busy = !on,
        ) {
            IconButton(onClick = { form.send() }, enabled = on) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
            }
            OverflowMenu(
                listOf(
                    (if (settings.wrap) R.string.wrap_off else R.string.wrap_on) to { vm.repo.prefs.set(settings.copy(wrap = !settings.wrap)) },
                    R.string.discard to { if (!form.sending) form.askDiscard() },
                ),
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (form.identityMissing) Note(stringResource(R.string.identity_missing))
            form.note?.let { Note(it) }
            OutlinedTextField(
                value = form.newsgroups, onValueChange = { form.newsgroups = it }, enabled = on,
                label = { Text(stringResource(R.string.group_field)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            // Solo hace falta si va a varios grupos, o si ya venía.
            if (',' in form.newsgroups || form.followupTo.isNotEmpty()) {
                OutlinedTextField(
                    value = form.followupTo, onValueChange = { form.followupTo = it }, enabled = on,
                    label = { Text(stringResource(R.string.followup_to)) }, singleLine = true,
                    supportingText = { Text(stringResource(R.string.followup_note)) },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = form.subject, onValueChange = { form.subject = it }, enabled = on,
                label = { Text(stringResource(R.string.subject)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.body, onValueChange = { form.body = it }, enabled = on,
                label = { Text(stringResource(R.string.message)) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
            )
            Text(
                stringResource(R.string.compose_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Lo que quedó sin publicar. */
@Composable
fun DraftsScreen(vm: MainViewModel) {
    val changes by vm.repo.changes.collectAsState()
    var list by remember { mutableStateOf<List<Draft>?>(null) }
    LaunchedEffect(changes) { list = vm.repo.drafts() }
    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.drafts), onBack = { vm.pop() })
        val drafts = list
        when {
            drafts == null -> Loading()
            drafts.isEmpty() -> EmptyState(stringResource(R.string.drafts_empty))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = ListSpacing) {
                items(drafts, key = { "${it.serverId} ${it.group} ${it.replyTo}" }) { d ->
                    Card(
                        onClick = { vm.compose(d.serverId, d.group, d.replyTo) }, shape = CardShape,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(d.subject.ifBlank { stringResource(R.string.word_no_subject) }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${d.newsgroups} · ${relative(d.updated)}", Modifier.padding(top = 4.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
