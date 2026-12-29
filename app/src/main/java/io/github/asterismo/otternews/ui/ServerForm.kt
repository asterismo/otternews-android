/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.ConnectionTest
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.news.UntrustedCertificateException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** Un servidor conocido, con los mismos datos que trae el escritorio. Todos con SSL/TLS en el 563. */
class KnownServer(val name: String, val host: String, val note: Int) {
    companion object {
        val all = listOf(
            KnownServer("tilde.club", "news.tilde.club", R.string.known_tilde_club),
            KnownServer("tilde.green", "news.tilde.green", R.string.known_tilde_green),
            KnownServer("Eternal September", "news.eternal-september.org", R.string.known_eternal),
        )
    }
}

fun defaultPort(s: Security) = if (s == Security.TLS) 563 else 119

/** Los datos de un servidor mientras se completan. Sobrevive a girar el teléfono. */
class ServerForm(private val vm: MainViewModel, val original: Server?) {
    var name by mutableStateOf(original?.name.orEmpty())
    var host by mutableStateOf(original?.host.orEmpty())
    var security by mutableStateOf(if (original == null) Security.TLS else original.security)
        private set
    var port by mutableStateOf((original?.port ?: defaultPort(Security.TLS)).toString())
    var username by mutableStateOf(original?.username.orEmpty())
    var password by mutableStateOf(original?.password.orEmpty())
    var fromName by mutableStateOf(original?.fromName.orEmpty())
    var fromEmail by mutableStateOf(original?.fromEmail.orEmpty())
    var organization by mutableStateOf(original?.organization.orEmpty())
    var signature by mutableStateOf(original?.signature.orEmpty())

    var note by mutableStateOf<Int?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var certificate by mutableStateOf<UntrustedCertificateException?>(null)
        private set

    /** La huella aceptada y para qué servidor: si cambia el nombre, no vale más. */
    private var accepted: Pair<String, String>? = original?.acceptedCert?.let { original.host to it }
    private var job: Job? = null

    val valid: Boolean get() = host.isNotBlank() && port.toIntOrNull() in 1..65535 && security != null

    fun choose(s: Security) {
        // Un servidor que venía sin cifrar usaba el 119.
        if (port == defaultPort(security ?: Security.STARTTLS).toString()) port = defaultPort(s).toString()
        security = s
    }

    fun use(k: KnownServer) {
        name = k.name
        host = k.host
        security = Security.TLS
        port = defaultPort(Security.TLS).toString()
        note = k.note
        error = null
    }

    /** De un enlace a un servidor que no está. */
    fun prefill(h: String, p: Int, s: Security) {
        host = h
        security = s
        port = p.toString()
    }

    fun testAndSave() {
        if (!valid || busy) return
        error = null
        certificate = null
        busy = true
        job = vm.viewModelScope.launch {
            try {
                val t = vm.repo.testConnection(server())
                security = t.security
                store(t)
            } catch (e: UntrustedCertificateException) {
                certificate = e
            } catch (e: IOException) {
                error = vm.friendly(e)
            } finally {
                busy = false
            }
        }
    }

    /** Aunque la prueba haya fallado; por ejemplo, porque no hay conexión. */
    fun saveAnyway() {
        if (!valid || busy) return
        job = vm.launch { store(null) }
    }

    fun acceptCertificate() {
        val c = certificate ?: return
        accepted = host.trim() to c.fingerprint
        testAndSave()
    }

    fun rejectCertificate() {
        certificate = null
    }

    fun cancel() {
        job?.cancel()
    }

    private suspend fun store(t: ConnectionTest?) {
        val id = vm.repo.saveServer(server())
        if (t != null) vm.message = vm.testSummary(t)
        vm.pop()
        vm.repo.refresh(vm.server(id) ?: return)
        // Recién agregado: lo que sigue es elegir los grupos.
        if (original == null) vm.push(Screen.Groups(id))
    }

    private fun server() = Server(
        id = original?.id ?: 0,
        name = name.trim().ifEmpty { host.trim() },
        host = host.trim(), port = port.toInt(), security = security,
        username = username.trim(), password = password,
        fromName = fromName.trim(), fromEmail = fromEmail.trim(), signature = signature.trimEnd(),
        organization = organization.trim(),
        acceptedCert = accepted?.takeIf { it.first == host.trim() }?.second,
    )
}
