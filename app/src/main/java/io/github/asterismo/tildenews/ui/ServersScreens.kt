/*
 * TildeNews — Usenet for the tildeverse
 * Copyright (C) 2026 Santiago Roland
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.tildenews.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.asterismo.tildenews.data.Server
import io.github.asterismo.tildenews.nntp.Security

@Composable
fun ServersScreen(vm: MainViewModel) {
    var servers by remember { mutableStateOf<List<Server>?>(null) }
    LaunchedEffect(Unit) { vm.launch { servers = vm.repo.servers() } }

    Column(Modifier.fillMaxSize()) {
        AppBar("TildeNews", "Servidores")
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = servers
            when {
                list == null -> Loading()
                list.isEmpty() -> EmptyState(
                    "Todavía no hay servidores.\n\nTocá + para agregar uno: " +
                        "por ejemplo el servidor de noticias de tu tilde."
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
                                    Icon(Icons.Filled.Edit, contentDescription = "Editar servidor")
                                }
                            }
                        }
                    }
                }
            }
            AddButton(Modifier.align(Alignment.BottomEnd), "Agregar servidor") { vm.push(Screen.EditServer(null)) }
        }
    }
}

private fun securityLabel(s: Security) = when (s) {
    Security.TLS -> "TLS"
    Security.STARTTLS -> "STARTTLS"
    Security.NONE -> "sin cifrar"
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
            if (server == null) "Nuevo servidor" else "Editar servidor",
            onBack = { vm.pop() },
            busy = busy,
        ) {
            if (server != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Borrar servidor")
                }
            }
            IconButton(onClick = {
                val s = current()
                if (s == null) {
                    vm.message = "Falta el servidor o el puerto no es válido"
                } else {
                    vm.launch {
                        vm.repo.saveServer(s)
                        vm.pop()
                    }
                }
            }) {
                Icon(Icons.Filled.Check, contentDescription = "Guardar")
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionTitle("Conexión")
            Field("Nombre (opcional)", name) { name = it }
            Field("Servidor", host, keyboard = KeyboardType.Uri) { host = it }
            Text("Seguridad", style = MaterialTheme.typography.labelLarge)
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
                            Security.TLS -> "TLS (puerto 563, recomendado)"
                            Security.STARTTLS -> "STARTTLS (puerto 119)"
                            Security.NONE -> "Sin cifrar (puerto 119)"
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            if (security == Security.NONE && password.isNotEmpty()) {
                Text(
                    "Ojo: sin cifrar, la contraseña viaja en texto plano.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Field("Puerto", port, keyboard = KeyboardType.Number) { port = it.filter(Char::isDigit) }
            Field("Usuario (si el servidor lo pide)", username) { username = it }
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text("Contraseña") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (server != null && server.username.isNotBlank() && server.password.isEmpty()) {
                    "No se pudo recuperar la contraseña guardada (por ejemplo, tras restaurar un respaldo en otro teléfono). Escribila de nuevo."
                } else {
                    "La contraseña se guarda cifrada con una clave del almacén seguro de Android, que no sale del teléfono."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = {
                    val s = current()
                    if (s == null) {
                        vm.message = "Falta el servidor o el puerto no es válido"
                    } else {
                        busy = true
                        testResult = null
                        vm.launch(onDone = { busy = false }) { testResult = "Conexión correcta. " + vm.repo.testConnection(s) }
                    }
                },
                enabled = !busy,
            ) { Text("Probar conexión") }
            testResult?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            SectionTitle("Identidad para publicar")
            Field("Nombre", fromName) { fromName = it }
            Field("Correo (va en el encabezado From)", fromEmail, keyboard = KeyboardType.Email) { fromEmail = it }
            OutlinedTextField(
                value = signature, onValueChange = { signature = it },
                label = { Text("Firma (opcional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "La firma se agrega después de la línea \"-- \", como es costumbre en Usenet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmDelete && server != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Borrar ${server.name}?") },
            text = { Text("Se borran también los grupos suscritos, los mensajes guardados y las marcas de leído de este servidor.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.launch {
                        vm.repo.deleteServer(server)
                        vm.popTo { it == Screen.Servers }
                    }
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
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
