/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.CertProblem
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.news.UntrustedCertificateException

@Composable
fun ServersScreen(vm: MainViewModel) {
    var servers by remember { mutableStateOf<List<Server>?>(null) }
    LaunchedEffect(Unit) { vm.launch { servers = vm.repo.servers() } }

    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.app_name), stringResource(R.string.servers)) {
            OverflowMenu(
                listOf(
                    R.string.log to { vm.push(Screen.Log) },
                    R.string.about to { vm.push(Screen.About) },
                ),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = servers
            when {
                list == null -> Loading()
                list.isEmpty() -> EmptyState(
                    stringResource(R.string.home_empty)
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 88.dp),
                    verticalArrangement = ListSpacing,
                ) {
                    items(list, key = { it.id }) { s ->
                        ClickCard(onClick = { if (s.security == null) vm.editServer(s) else vm.push(Screen.Groups(s)) }) {
                            Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (s.security == null) stringResource(R.string.server_unencrypted) else listOf(
                                            "${s.host}:${s.port}", securityLabel(s.security), s.username,
                                        ).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (s.security == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { vm.editServer(s) }) {
                                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.server_edit))
                                }
                            }
                        }
                    }
                }
            }
            AddButton(Modifier.align(Alignment.BottomEnd), stringResource(R.string.server_add)) { vm.editServer(null) }
        }
    }
}

private fun securityLabel(s: Security) = if (s == Security.TLS) "SSL/TLS" else "STARTTLS"

@Composable
fun EditServerScreen(vm: MainViewModel, form: ServerForm) {
    var confirmDelete by remember { mutableStateOf(false) }
    val server = form.original
    val on = !form.busy
    DisposableEffect(form) { onDispose { if (vm.stack.none { it is Screen.EditServer && it.form === form }) form.cancel() } }

    Column(Modifier.fillMaxSize().imePadding()) {
        AppBar(
            stringResource(if (server == null) R.string.server_add else R.string.server_edit),
            subtitle = if (form.busy) stringResource(R.string.testing) else null,
            onBack = { vm.pop() },
            busy = form.busy,
        ) {
            if (server != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.server_delete))
                }
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (server == null) {
                SectionTitle(stringResource(R.string.known_servers))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in KnownServer.all) {
                        FilterChip(selected = form.host == k.host, onClick = { form.use(k) }, enabled = on, label = { Text(k.name) })
                    }
                }
                form.note?.let { Note(stringResource(it)) }
            }
            SectionTitle(stringResource(R.string.connection))
            Field(stringResource(R.string.name_optional), form.name, on) { form.name = it }
            Field(stringResource(R.string.server), form.host, on, KeyboardType.Uri) { form.host = it }
            Text(stringResource(R.string.security), style = MaterialTheme.typography.labelLarge)
            for ((opt, label) in listOf(Security.TLS to R.string.security_tls, Security.STARTTLS to R.string.security_starttls)) {
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = form.security == opt, enabled = on, role = Role.RadioButton) { form.choose(opt) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = form.security == opt, onClick = null, enabled = on)
                    Text(stringResource(label), modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (form.security == null) Note(stringResource(R.string.server_unencrypted), bad = true)
            Field(stringResource(R.string.port), form.port, on, KeyboardType.Number) { v -> form.port = v.filter { it in '0'..'9' }.take(5) }
            Field(stringResource(R.string.user_optional), form.username, on) { form.username = it }
            OutlinedTextField(
                value = form.password, onValueChange = { form.password = it }, enabled = on,
                label = { Text(stringResource(R.string.password)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            val lost = server != null && server.username.isNotBlank() && server.password.isEmpty()
            Note(stringResource(if (lost) R.string.password_lost else R.string.password_note))

            Spacer(Modifier.height(8.dp))
            SectionTitle(stringResource(R.string.identity))
            Field(stringResource(R.string.full_name), form.fromName, on) { form.fromName = it }
            Field(stringResource(R.string.email_public), form.fromEmail, on, KeyboardType.Email) { form.fromEmail = it }
            OutlinedTextField(
                value = form.signature, onValueChange = { form.signature = it }, enabled = on,
                label = { Text(stringResource(R.string.signature)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Note(stringResource(R.string.signature_note))

            form.error?.let { Note(it, bad = true) }
            Button(onClick = { form.testAndSave() }, enabled = on && form.valid, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.test_and_save))
            }
            if (form.error != null) {
                OutlinedButton(onClick = { form.saveAnyway() }, enabled = on && form.valid, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.save_anyway))
                }
            }
        }
    }

    form.certificate?.let { CertificateDialog(it, onAccept = { form.acceptCertificate() }, onReject = { form.rejectCertificate() }) }
    if (confirmDelete && server != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.server_delete_title, server.name)) },
            text = { Text(stringResource(R.string.server_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.launch {
                        vm.repo.deleteServer(server)
                        vm.popTo { it == Screen.Servers }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun CertificateDialog(c: UntrustedCertificateException, onAccept: () -> Unit, onReject: () -> Unit) {
    AlertDialog(
        onDismissRequest = onReject,
        title = { Text(stringResource(R.string.cert_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cert_text, c.host))
                for (p in c.problems) {
                    Text(
                        "• " + stringResource(
                            when (p) {
                                CertProblem.UNTRUSTED -> R.string.cert_untrusted
                                CertProblem.WRONG_NAME -> R.string.cert_wrong_name
                                CertProblem.EXPIRED -> R.string.cert_expired
                                CertProblem.NOT_YET_VALID -> R.string.cert_not_yet_valid
                            },
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(stringResource(R.string.cert_subject, c.subject), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.cert_issuer, c.issuer), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.cert_fingerprint), style = MaterialTheme.typography.labelMedium)
                Text(
                    c.fingerprint.uppercase().chunked(2).joinToString(":"),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                )
                Text(stringResource(R.string.cert_advice))
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.cert_accept)) } },
        dismissButton = { TextButton(onClick = onReject) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Note(text: String, bad: Boolean = false) = Text(
    text, style = MaterialTheme.typography.bodySmall,
    color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Field(
    label: String,
    value: String,
    enabled: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}
