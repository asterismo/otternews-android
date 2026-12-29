/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.OtterApp
import io.github.asterismo.otternews.CheckWorker
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.news.NewsUrl
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.data.ConnectionTest
import io.github.asterismo.otternews.data.FeedRow
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.HomeServer
import io.github.asterismo.otternews.data.NewsRepository
import io.github.asterismo.otternews.data.SearchField
import io.github.asterismo.otternews.data.SearchProgress
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.data.UnencryptedServerException
import io.github.asterismo.otternews.news.NntpException
import io.github.asterismo.otternews.news.BadAddressException
import io.github.asterismo.otternews.news.HttpException
import io.github.asterismo.otternews.news.InsecureRedirectException
import io.github.asterismo.otternews.news.NotAFeedException
import io.github.asterismo.otternews.news.NotBackupException
import io.github.asterismo.otternews.news.TooLargeException
import io.github.asterismo.otternews.news.NoEncryptionException
import io.github.asterismo.otternews.news.UntrustedCertificateException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Las pantallas. La pila es una lista común. */
sealed interface Screen {
    data object Home : Screen
    data object About : Screen
    data object Support : Screen
    data object Log : Screen
    data object Preferences : Screen
    data object Search : Screen
    class EditServer(val form: ServerForm) : Screen
    class Groups(val serverId: Long) : Screen
    class Topics(val serverId: Long, val group: String) : Screen

    /** [query] viene de una búsqueda: se resalta en el tema. */
    class TopicView(val serverId: Long, val group: String, val messageId: String, val query: String = "") : Screen
    data object Drafts : Screen
    class Backup(val form: BackupForm) : Screen
    class AddFeed(val form: FeedForm) : Screen
    class Compose(val form: ComposeForm) : Screen
}

/** Una pantalla en la pila. Con [id] guarda su estado mientras esté. */
class Entry(val id: Int, val screen: Screen)

/** Una pregunta en un diálogo. [action] corre solo si se acepta. */
class Ask(val title: String, val text: String?, @StringRes val ok: Int, val action: () -> Unit)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val repo: NewsRepository = (app as OtterApp).repo

    private var nextId = 0
    val stack = mutableStateListOf(Entry(nextId++, Screen.Home))

    /** Un aviso de una línea, abajo. */
    var message by mutableStateOf<String?>(null)
    var ask by mutableStateOf<Ask?>(null)

    /** Los grupos suscriptos de cada servidor; null mientras se cargan. */
    var home by mutableStateOf<List<HomeServer>?>(null)
        private set

    /** Los canales con sus entradas sin leer. */
    var feeds by mutableStateOf<List<Pair<FeedRow, GroupRow>>>(emptyList())
        private set

    /** Lo último que se buscó en todos los grupos, para volver a los resultados. */
    val search = SearchState(this)

    init {
        viewModelScope.launch {
            repo.servers.combine(repo.changes) { s, _ -> s }.collectLatest {
                if (it == null) return@collectLatest
                feeds = repo.feeds()
                home = repo.home()
            }
        }
        viewModelScope.launch {
            repo.servers.first { it != null }
            repo.refreshAll()
        }
    }

    fun push(s: Screen) {
        stack.add(Entry(nextId++, s))
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.size - 1)
    }

    fun server(id: Long): Server? = repo.servers.value.orEmpty().firstOrNull { it.id == id }

    fun editServer(s: Server?) = push(Screen.EditServer(ServerForm(this, s)))

    /** El primer servidor, sin cuenta y con un toque. */
    fun readTildeClub() {
        val form = ServerForm(this, null).apply { use(KnownServer.all.first()) }
        push(Screen.EditServer(form))
        form.testAndSave()
    }

    fun askDeleteServer(s: Server) {
        ask = Ask(text(R.string.server_delete_title, s.name), text(R.string.server_delete_text), R.string.delete) {
            launch {
                repo.deleteServer(s)
                while (stack.size > 1) pop()
            }
        }
    }

    fun unsubscribe(g: GroupRow) = launch { repo.setSubscribed(g.serverId, g.name, false) }

    fun markAllRead(serverId: Long, group: String) = launch { repo.markAllRead(serverId, group) }

    /** Escribir en [group]: una respuesta a [replyTo], o un tema nuevo si es "". Si había un borrador, sigue ese. */
    fun compose(serverId: Long, group: String, replyTo: String = "") = launch {
        val s = server(serverId) ?: return@launch
        push(Screen.Compose(ComposeForm(this@MainViewModel, s, repo.group(serverId, group), replyTo)))
    }

    /** Una dirección tocada en un mensaje. */
    fun open(url: String) {
        NewsUrl.parse(url)?.let {
            openNews(it)
            return
        }
        try {
            getApplication<Application>().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            message = text(R.string.no_app_for_link)
        }
    }

    val support = getApplication<OtterApp>().support

    fun openSupport() {
        support.done()
        push(Screen.Support)
    }

    private fun openNews(u: NewsUrl) = launch {
        val all = repo.servers.first { it != null }.orEmpty()
        val at = u.host
        val id = u.messageId
        if (id != null) {
            val found = repo.locate(id, at?.takeIf { h -> all.any { it.host.equals(h, ignoreCase = true) } })
            if (found == null) message = text(R.string.link_not_found) else push(Screen.TopicView(found.first, found.second, id))
            return@launch
        }
        val group = u.group
        val known = all.filter { at == null || it.host.equals(at, ignoreCase = true) }
        when {
            // Un servidor que no está: se ofrece agregarlo.
            at != null && known.isEmpty() -> {
                val s = if (u.tls || u.port == 563) Security.TLS else Security.STARTTLS
                push(Screen.EditServer(ServerForm(this@MainViewModel, null).apply { prefill(at, u.port ?: defaultPort(s), s) }))
            }
            group == null -> push(Screen.Groups(known.first().id))
            else -> {
                val s = known.firstOrNull { repo.group(it.id, group).subscribed } ?: known.firstOrNull { s -> repo.groupList(s.id).any { it.name == group } }
                if (s == null) message = text(R.string.link_not_found) else push(Screen.Topics(s.id, group))
            }
        }
    }

    /** Lo que pide un aviso, o un enlace de otra app. */
    fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> NewsUrl.parse(intent.dataString.orEmpty())?.let { openNews(it) }
            CheckWorker.OPEN -> {
                val server = intent.getLongExtra(CheckWorker.SERVER, 0)
                val group = intent.getStringExtra(CheckWorker.GROUP) ?: return
                val message = intent.getStringExtra(CheckWorker.MESSAGE)
                push(if (message == null) Screen.Topics(server, group) else Screen.TopicView(server, group, message))
            }
        }
    }

    /** Lo que se estaba escribiendo se guarda aunque Android cierre la app. */
    fun saveUnfinished() {
        for (e in stack) (e.screen as? Screen.Compose)?.form?.keep()
    }

    /** Los errores terminan en el aviso de abajo. */
    fun launch(onDone: () -> Unit = {}, block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            message = friendly(e)
        } finally {
            onDone()
        }
    }

    fun text(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    fun plural(id: Int, n: Int): String = getApplication<Application>().resources.getQuantityString(id, n, n)

    /** Lo que se dice cuando la prueba de conexión anda. */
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
        is HttpException -> if (e.status == 404) text(R.string.error_http_404) else text(R.string.error_http, e.status)
        is NotBackupException -> text(R.string.backup_bad)
        is NotAFeedException -> text(R.string.error_not_feed)
        is BadAddressException -> text(R.string.error_address)
        is InsecureRedirectException -> text(R.string.error_insecure_redirect)
        is TooLargeException -> text(R.string.error_too_large)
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
        repo.closeAll()
    }
}

/** La búsqueda en todos los grupos. */
class SearchState(private val vm: MainViewModel) {
    var query by mutableStateOf("")
    var field by mutableStateOf(SearchField.TEXT)
        private set
    var progress by mutableStateOf<SearchProgress?>(null)
        private set
    private var job: Job? = null

    fun choose(f: SearchField) {
        field = f
        if (progress != null) start()
    }

    fun start() {
        job?.cancel()
        if (query.isBlank()) {
            progress = null
            return
        }
        val targets = vm.home.orEmpty().flatMap { it.groups } + vm.feeds.map { it.second }
        job = vm.viewModelScope.launch { vm.repo.search(query, field, targets).collect { progress = it } }
    }
}
