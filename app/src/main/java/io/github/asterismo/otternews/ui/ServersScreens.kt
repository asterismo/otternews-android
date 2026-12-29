/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Security

@Composable
fun ServersScreen(vm: MainViewModel) {
    var servers by remember { mutableStateOf<List<Server>?>(null) }
    LaunchedEffect(Unit) { vm.launch { servers = vm.repo.servers() } }

    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.app_name), stringResource(R.string.servers)) {
            IconButton(onClick = { vm.push(Screen.About) }) {
                Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.about))
            }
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
                        ClickCard(onClick = { vm.push(Screen.Groups(s)) }) {
                            Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${s.host}:${s.port} · " + securityLabel(s.security) +
                                            if (s.username.isNotBlank()) " · ${s.username}" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { vm.push(Screen.EditServer(s)) }) {
                                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.server_edit))
                                }
                            }
                        }
                    }
                }
            }
            AddButton(Modifier.align(Alignment.BottomEnd), stringResource(R.string.server_add)) { vm.push(Screen.EditServer(null)) }
        }
    }
}

@Composable
private fun securityLabel(s: Security) = when (s) {
    Security.TLS -> "TLS"
    Security.STARTTLS -> "STARTTLS"
    Security.NONE -> stringResource(R.string.unencrypted)
}

private fun defaultPort(s: Security) = if (s == Security.TLS) 563 else 119

@Composable
fun EditServerScreen(vm: MainViewModel, server: Server?) {
    var name by remember { mutableStateOf(server?.name.orEmpty()) }
    var host by remember { mutableStateOf(server?.host.orEmpty()) }
    var security by remember { mutableStateOf(server?.security ?: Security.TLS) }
    var port by remember { mutableStateOf((server?.port ?: 563).toString()) }
    var username by remember { mutableStateOf(server?.username.orEmpty()) }
    var password by remember { mutableStateOf(server?.password.orEmpty()) }
    var fromName by remember { mutableStateOf(server?.fromName.orEmpty()) }
    var fromEmail by remember { mutableStateOf(server?.fromEmail.orEmpty()) }
    var signature by remember { mutableStateOf(server?.signature.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun current(): Server? {
        val p = port.trim().toIntOrNull()
        if (host.isBlank() || p == null || p !in 1..65535) return null
        return Server(
            id = server?.id ?: 0,
            name = name.trim().ifEmpty { host.trim() },
            host = host.trim(), port = p, security = security,
            username = username.trim(), password = password,
            fromName = fromName.trim(), fromEmail = fromEmail.trim(), signature = signature.trimEnd(),
        )
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            if (server == null) stringResource(R.string.server_add) else stringResource(R.string.server_edit),
            onBack = { vm.pop() },
            busy = busy,
        ) {
            if (server != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.server_delete))
                }
            }
            IconButton(onClick = {
                val s = current()
                if (s == null) {
                    vm.message = vm.text(R.string.server_invalid)
                } else {
                    vm.launch {
                        vm.repo.saveServer(s)
                        vm.pop()
                    }
                }
            }) {
                Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save))
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionTitle(stringResource(R.string.connection))
            Field(stringResource(R.string.name_optional), name) { name = it }
            Field(stringResource(R.string.server), host, keyboard = KeyboardType.Uri) { host = it }
            Text(stringResource(R.string.security), style = MaterialTheme.typography.labelLarge)
            Security.entries.forEach { opt ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = security == opt, onClick = {
                        if (port == defaultPort(security).toString()) port = defaultPort(opt).toString()
                        security = opt
                    }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = security == opt, onClick = null)
                    Text(
                        when (opt) {
                            Security.TLS -> stringResource(R.string.security_tls)
                            Security.STARTTLS -> stringResource(R.string.security_starttls)
                            Security.NONE -> stringResource(R.string.security_none)
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            if (security == Security.NONE && password.isNotEmpty()) {
                Text(
                    stringResource(R.string.security_none_warning),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Field(stringResource(R.string.port), port, keyboard = KeyboardType.Number) { port = it.filter(Char::isDigit) }
            Field(stringResource(R.string.user_optional), username) { username = it }
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text(stringResource(R.string.password)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (server != null && server.username.isNotBlank() && server.password.isEmpty()) {
                    stringResource(R.string.password_lost)
                } else {
                    stringResource(R.string.password_note)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = {
                    val s = current()
                    if (s == null) {
                        vm.message = vm.text(R.string.server_invalid)
                    } else {
                        busy = true
                        testResult = null
                        vm.launch(onDone = { busy = false }) { testResult = vm.testSummary(vm.repo.testConnection(s)) }
                    }
                },
                enabled = !busy,
            ) { Text(stringResource(R.string.test_connection)) }
            testResult?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            SectionTitle(stringResource(R.string.identity))
            Field(stringResource(R.string.full_name), fromName) { fromName = it }
            Field(stringResource(R.string.email_public), fromEmail, keyboard = KeyboardType.Email) { fromEmail = it }
            OutlinedTextField(
                value = signature, onValueChange = { signature = it },
                label = { Text(stringResource(R.string.signature)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.signature_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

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
private fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}
