/*
 * TildeNews — Usenet for the tildeverse
 * Copyright (C) 2026 Santiago Roland
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.tildenews.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.asterismo.tildenews.data.GroupRow
import io.github.asterismo.tildenews.data.NewsRepository
import io.github.asterismo.tildenews.data.Server
import io.github.asterismo.tildenews.data.Store
import io.github.asterismo.tildenews.nntp.NntpException
import io.github.asterismo.tildenews.nntp.Topic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The app's screens; the back stack is a plain list. */
sealed interface Screen {
    data object Servers : Screen
    data class EditServer(val server: Server?) : Screen
    data class Groups(val server: Server) : Screen
    data class Topics(val server: Server, val group: GroupRow) : Screen
    data class TopicView(val server: Server, val group: GroupRow, val topic: Topic) : Screen
    data class Compose(val server: Server, val group: GroupRow, val replyTo: String?) : Screen
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val repo = NewsRepository(Store(app))

    val stack = mutableStateListOf<Screen>(Screen.Servers)

    /** One-line message for the snackbar. */
    var message by mutableStateOf<String?>(null)

    /** Last sync time per "serverId/group", so going back does not hit the network again. */
    private val lastSync = HashMap<String, Long>()

    fun push(s: Screen) {
        stack.add(s)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.size - 1)
    }

    /** Replace the current screen (e.g. after saving a server, go back to the list). */
    fun popTo(predicate: (Screen) -> Boolean) {
        while (stack.size > 1 && !predicate(stack.last())) stack.removeAt(stack.size - 1)
    }

    fun needsSync(server: Server, group: String): Boolean {
        val t = lastSync["${server.id}/$group"] ?: return true
        return System.currentTimeMillis() - t > SYNC_INTERVAL_MS
    }

    fun markSynced(server: Server, group: String) {
        lastSync["${server.id}/$group"] = System.currentTimeMillis()
    }

    fun invalidate(server: Server, group: String) {
        lastSync.remove("${server.id}/$group")
    }

    /** Run [block] in the ViewModel scope; errors become a snackbar message. */
    fun launch(onDone: () -> Unit = {}, block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = friendly(e)
        } finally {
            onDone()
        }
    }

    override fun onCleared() {
        // Close sockets politely (QUIT) without blocking the main thread.
        Thread { runBlocking { repo.closeAll() } }.start()
    }

    companion object {
        private const val SYNC_INTERVAL_MS = 5 * 60 * 1000L

        fun friendly(e: Throwable): String = when (e) {
            is UnknownHostException -> "No se encontró el servidor (${e.message})"
            is SocketTimeoutException -> "El servidor no responde"
            is ConnectException -> "No se pudo conectar: ${e.message}"
            is SSLException -> "Error de TLS: ${e.message}"
            is NntpException -> when (e.code) {
                411 -> "Ese grupo no existe en el servidor"
                430, 423 -> "El artículo ya no está en el servidor"
                440 -> "El servidor no permite publicar"
                441 -> "El servidor rechazó el mensaje: ${e.message}"
                480, 481, 482 -> "Usuario o contraseña incorrectos"
                502 -> "Acceso denegado por el servidor"
                else -> "El servidor respondió: ${e.message}"
            }
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
