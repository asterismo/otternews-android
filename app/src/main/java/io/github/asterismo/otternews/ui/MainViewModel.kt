/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.ConnectionTest
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.NewsRepository
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.data.Store
import io.github.asterismo.otternews.data.UnencryptedServerException
import io.github.asterismo.otternews.news.NntpException
import io.github.asterismo.otternews.news.NoEncryptionException
import io.github.asterismo.otternews.news.Topic
import io.github.asterismo.otternews.news.UntrustedCertificateException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The app's screens; the back stack is a plain list. */
sealed interface Screen {
    data object Servers : Screen
    data object About : Screen
    data object Log : Screen
    class EditServer(val form: ServerForm) : Screen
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

    fun editServer(s: Server?) = push(Screen.EditServer(ServerForm(this, s)))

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

    fun text(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    /** What "Test connection" shows when it works. */
    fun testSummary(t: ConnectionTest): String = listOfNotNull(
        text(R.string.test_ok),
        if (t.authenticated) text(R.string.test_logged_in) else null,
        text(if (t.postingAllowed) R.string.test_posting else R.string.test_read_only),
    ).joinToString(" ")

    fun friendly(e: Throwable): String = when (e) {
        is UnknownHostException -> text(R.string.error_unknown_host)
        is SocketTimeoutException -> text(R.string.error_timeout)
        is ConnectException -> text(R.string.error_connect)
        is UntrustedCertificateException -> text(R.string.error_certificate, e.host)
        is NoEncryptionException -> text(R.string.error_no_encryption)
        is UnencryptedServerException -> text(R.string.server_unencrypted)
        is SSLException -> text(R.string.error_tls, e.message.orEmpty())
        is NntpException -> when (e.code) {
            411 -> text(R.string.error_no_group)
            430, 423 -> text(R.string.error_gone)
            440 -> text(R.string.error_no_posting)
            441 -> text(R.string.error_rejected, e.message.orEmpty())
            480, 481, 482 -> text(R.string.error_auth)
            502 -> text(R.string.error_denied)
            else -> text(R.string.error_server, e.message.orEmpty())
        }
        else -> text(R.string.error_other, e.message ?: e.javaClass.simpleName)
    }

    override fun onCleared() {
        // Close sockets politely (QUIT) without blocking the main thread.
        Thread { runBlocking { repo.closeAll() } }.start()
    }

    companion object {
        private const val SYNC_INTERVAL_MS = 5 * 60 * 1000L
    }
}
