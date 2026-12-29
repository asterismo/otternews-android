/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import io.github.asterismo.otternews.BuildConfig
import io.github.asterismo.otternews.news.Addresses
import io.github.asterismo.otternews.news.Article
import io.github.asterismo.otternews.news.ArticleParser
import io.github.asterismo.otternews.news.ConfigText
import io.github.asterismo.otternews.news.FeedEntries
import io.github.asterismo.otternews.news.FullBackup
import io.github.asterismo.otternews.news.KeyFile
import io.github.asterismo.otternews.news.ServerConf
import io.github.asterismo.otternews.news.FeedParser
import io.github.asterismo.otternews.news.Http
import io.github.asterismo.otternews.news.NotAFeedException
import io.github.asterismo.otternews.news.Opml
import io.github.asterismo.otternews.news.Xml
import io.github.asterismo.otternews.news.Fold
import io.github.asterismo.otternews.news.NetLog
import io.github.asterismo.otternews.news.Newsrc
import io.github.asterismo.otternews.news.NntpClient
import io.github.asterismo.otternews.news.NntpException
import io.github.asterismo.otternews.news.Overview
import io.github.asterismo.otternews.news.Posting
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.news.Threader
import io.github.asterismo.otternews.news.Topic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class ConnectionTest(val postingAllowed: Boolean, val authenticated: Boolean, val security: Security)

/** El servidor vino configurado sin cifrar y todavía no se eligió cómo cifrarlo. */
class UnencryptedServerException(name: String) : IOException("$name is not encrypted")

/** En qué anda un servidor. */
sealed interface SyncState {
    data object Syncing : SyncState
    class Failed(val error: Exception) : SyncState
}

/** Un servidor con sus grupos suscriptos, para el inicio. */
data class HomeServer(val server: Server, val groups: List<GroupRow>)

/** Un tema y los números de sus mensajes sin leer. */
data class TopicRow(val topic: Topic, val unread: List<Long>)

enum class SearchField { SUBJECT, AUTHOR, TEXT }

data class SearchHit(val group: GroupRow, val topic: Topic, val count: Int)

data class SearchProgress(val searched: Int, val total: Int, val hits: List<SearchHit>, val done: Boolean)

/** Habla con los servidores y mantiene la copia local. Una conexión por servidor, en paralelo entre servidores. */
class NewsRepository(private val context: Context) {
    val store = Store(context)
    val prefs = Prefs(File(context.filesDir, "otternews.conf"))

    /** Lo que se habló con los servidores, sin contraseñas ni mensajes. Vive solo en memoria. */
    val log = NetLog()

    /** Lo que sigue aunque se cierre la pantalla. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** null mientras se cargan. */
    val servers: StateFlow<List<Server>?> get() = _servers
    private val _servers = MutableStateFlow<List<Server>?>(null)

    /** Sube cada vez que cambian los grupos, los mensajes o las marcas. */
    val changes: StateFlow<Int> get() = _changes
    private val _changes = MutableStateFlow(0)

    val states: StateFlow<Map<Long, SyncState>> get() = _states
    private val _states = MutableStateFlow<Map<Long, SyncState>>(emptyMap())

    /** Un servidor lento no frena a los demás: cada uno tiene su turno. */
    private class Slot {
        val mutex = Mutex()
        var client: NntpClient? = null
    }

    private val slots = ConcurrentHashMap<Long, Slot>()
    private val newsrcs = ConcurrentHashMap<Long, Newsrc>()
    private val jobs = ConcurrentHashMap<Long, Job>()
    /** Los canales que no se pudieron actualizar. */
    val feedErrors: StateFlow<Map<String, Exception>> get() = _feedErrors
    private val _feedErrors = MutableStateFlow<Map<String, Exception>>(emptyMap())
    private val http = Http(log)

    private val lastSync = ConcurrentHashMap<Pair<Long, String>, Long>()

    init {
        scope.launch { reloadServers() }
    }

    fun changed() = _changes.update { it + 1 }

    private suspend fun reloadServers() {
        _servers.value = io { store.servers() }
    }

    // ------------------------------------------------------------------ grupos

    private fun newsrc(serverId: Long): Newsrc = newsrcs.getOrPut(serverId) { Newsrc(store.newsrc(serverId)) }

    /** Cambia las marcas o las suscripciones y las guarda. */
    private suspend fun <T> editNewsrc(serverId: Long, block: (Newsrc) -> T): T = io {
        val n = newsrc(serverId)
        synchronized(n) {
            val r = block(n)
            store.saveNewsrc(serverId, n.toString())
            r
        }
    }.also { changed() }

    suspend fun home(): List<HomeServer> = io {
        (_servers.value ?: store.servers()).map { s ->
            val known = store.groups(s.id).associateBy { it.name }
            HomeServer(s, newsrc(s.id).subscribed.map { g -> withUnread(known[g] ?: GroupRow(s.id, g)) })
        }
    }

    private fun withUnread(g: GroupRow): GroupRow {
        val n = newsrc(g.serverId)
        return g.copy(subscribed = n.isSubscribed(g.name), unread = n.unread(g.name, store.numbers(g.serverId, g.name)).size, whole = g.name in store.whole(g.serverId), notify = g.name !in store.silent(g.serverId))
    }

    suspend fun group(serverId: Long, name: String): GroupRow = io {
        if (serverId == GroupRow.FEEDS) withUnread(store.feeds().firstOrNull { it.id == name }?.row() ?: GroupRow(serverId, name, status = "n"))
        else withUnread(store.group(serverId, name) ?: GroupRow(serverId, name))
    }

    // ----------------------------------------------------------------- canales

    private fun FeedRow.row() = GroupRow(GroupRow.FEEDS, id, title, status = "n")

    /** Los canales con sus entradas sin leer. El título va en la descripción. */
    suspend fun feeds(): List<Pair<FeedRow, GroupRow>> = io { store.feeds().map { it to withUnread(it.row()) } }

    suspend fun probeFeed(address: String): Http.Probe = io { http.probe(address) }

    /** Agrega un canal, o devuelve el que ya estaba con esa dirección. */
    suspend fun addFeed(url: String, title: String, site: String?): FeedRow = io {
        store.feeds().firstOrNull { it.url.equals(url, ignoreCase = true) }
            ?: FeedRow(store.newFeedId(), title.ifBlank { url }, url, site.orEmpty()).also { store.saveFeed(it) }
    }.also { changed() }

    /** Con un nombre vacío vuelve a usar el del canal. */
    suspend fun renameFeed(f: FeedRow, title: String) {
        io { store.saveFeed(if (title.isBlank()) f.copy(titleAuto = true, etag = "", lastModified = "") else f.copy(title = title.trim(), titleAuto = false)) }
        changed()
    }

    suspend fun deleteFeed(f: FeedRow) {
        io { store.deleteFeed(f.id) }
        _feedErrors.update { it - f.id }
        editNewsrc(GroupRow.FEEDS) { it.forget(f.id) }
    }

    /** Baja un canal. Devuelve cuántas entradas nuevas trajo. */
    suspend fun syncFeed(id: String): Int = io {
        val f = store.feeds().firstOrNull { it.id == id } ?: return@io 0
        val seen = store.guids(id)
        try {
            // Si no hay nada guardado, el pedido no puede ser «solo si cambió».
            val r = http.get(f.url, f.etag.takeIf { seen.isNotEmpty() }, f.lastModified.takeIf { seen.isNotEmpty() })
            var added = 0
            r.body?.let { body ->
                val feed = FeedParser.parse(Xml.decode(body, r.charset), r.url) ?: throw NotAFeedException(f.url)
                val fresh = FeedEntries.fresh(id, feed, seen.keys, maxOf(seen.values.maxOrNull() ?: 0, store.maxNumber(GroupRow.FEEDS, id)))
                store.addEntries(id, fresh, feed.items.mapTo(HashSet()) { it.guid }, System.currentTimeMillis())
                // Pudo cambiar o borrarse mientras bajaba.
                store.feeds().firstOrNull { it.id == id }?.let {
                    store.saveFeed(
                        it.copy(
                            title = if (it.titleAuto) feed.title else it.title, site = it.site.ifEmpty { feed.link.orEmpty() },
                            etag = r.etag.orEmpty(), lastModified = r.lastModified.orEmpty(),
                        ),
                    )
                } ?: store.deleteFeed(id)
                added = fresh.size
            }
            _feedErrors.update { it - id }
            lastSync[GroupRow.FEEDS to id] = System.currentTimeMillis()
            if (r.body != null) changed()
            added
        } catch (e: IOException) {
            _feedErrors.update { it + (id to e) }
            throw e
        }
    }

    /** Todos, de a cuatro. Un canal que falla no frena a los demás. */
    suspend fun syncFeeds(): Int = coroutineScope {
        val turn = Semaphore(4)
        val all = io { store.feeds() }
        _states.update { if (all.isEmpty()) it else it + (GroupRow.FEEDS to SyncState.Syncing) }
        try {
            all.map { f ->
                async {
                    turn.withPermit {
                        try {
                            syncFeed(f.id)
                        } catch (_: IOException) {
                            0
                        }
                    }
                }
            }.awaitAll().sum()
        } finally {
            _states.update { it - GroupRow.FEEDS }
        }
    }

    fun refreshFeeds(): Job = jobs.compute(GroupRow.FEEDS) { _, old -> old?.takeIf { it.isActive } ?: scope.launch { syncFeeds() } }!!

    /** Suma los canales de una lista OPML. Devuelve cuántos no estaban. */
    suspend fun importOpml(data: ByteArray): Int? {
        val list = Opml.parse(Xml.decode(data)) ?: return null
        val before = io { store.feeds() }.size
        for (e in list) if (runCatching { Http.normalize(e.url) }.isSuccess) addFeed(e.url, e.title, e.site)
        refreshFeeds()
        return io { store.feeds() }.size - before
    }

    suspend fun exportOpml(title: String): ByteArray = io {
        Opml.write(title, store.feeds().map { Opml.Entry(it.title, it.url, it.site) }).toByteArray()
    }

    /** Lo nuevo de un grupo o de un canal. */
    suspend fun syncAny(server: Server?, serverId: Long, group: String): Int =
        if (serverId == GroupRow.FEEDS) syncFeed(group) else server?.let { syncGroup(it, group) } ?: 0

    /** Todos los del servidor, con la suscripción de cada uno. */
    suspend fun groupList(serverId: Long): List<GroupRow> = io {
        val n = newsrc(serverId)
        store.groups(serverId).map { it.copy(subscribed = n.isSubscribed(it.name)) }
    }

    suspend fun refreshGroupList(server: Server) {
        val (active, descriptions) = withClient(server) { c -> c.listActive() to c.listNewsgroups() }
        io { store.replaceGroupList(server.id, active, descriptions) }
        changed()
    }

    suspend fun setSubscribed(serverId: Long, group: String, on: Boolean) = editNewsrc(serverId) { it.setSubscribed(group, on) }

    fun isStale(serverId: Long, group: String): Boolean =
        System.currentTimeMillis() - (lastSync[serverId to group] ?: 0) > SYNC_INTERVAL_MS

    /** Baja los encabezados nuevos. Devuelve cuántos mensajes nuevos llegaron. */
    suspend fun syncGroup(server: Server, group: String): Int {
        val cached = io { store.maxNumber(server.id, group) }
        val initial = prefs.now.initialArticles
        var from = 0L
        var got = 0
        val low = withClient(server) { c ->
            val status = c.group(group)
            from = if (cached > 0) maxOf(cached + 1, status.low) else maxOf(status.low, status.high - initial + 1)
            val all = ArrayList<Overview>()
            var lo = from
            while (lo <= status.high) {
                val hi = minOf(lo + CHUNK - 1, status.high)
                all += c.overview(lo, hi)
                lo = hi + 1
            }
            // Hay servidores que devuelven el último cuando el rango está vacío.
            val fresh = all.filter { it.number >= from }
            store.insertOverviews(server.id, group, fresh)
            store.expireBelow(server.id, group, status.low)
            got = fresh.size
            editNow(server.id) { n ->
                // La primera vez solo se bajan los últimos: lo anterior cuenta como leído.
                if (cached == 0L && !n.hasMarks(group)) n.mark(group, 1, from - 1)
                n.mark(group, 1, status.low - 1)
                val me = server.fromEmail
                if (me.isNotBlank()) {
                    for (o in fresh) if (Addresses.address(o.from).equals(me, ignoreCase = true)) n.mark(group, o.number)
                }
            }
            status.low
        }
        lastSync[server.id to group] = System.currentTimeMillis()
        if (got > 0 || low > cached) changed()
        return got
    }

    // ---------------------------------------------------------- grupos enteros

    /** Los que ya no están en el servidor, para no pedirlos cada vez. */
    private val goneArticles = ConcurrentHashMap.newKeySet<Pair<Long, String>>()

    private fun mayDownload(): Boolean {
        if (!prefs.now.wifiOnly) return true
        val m = context.getSystemService(ConnectivityManager::class.java)
        return m.getNetworkCapabilities(m.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    /** Baja lo que falta de un grupo entero, de a tandas para que mientras tanto se pueda leer. */
    private suspend fun downloadWhole(server: Server, group: String) {
        val missing = io { store.missingArticles(server.id, group) }.filter { (server.id to it) !in goneArticles }
        for (batch in missing.chunked(BATCH)) {
            if (!mayDownload() || group !in io { store.whole(server.id) }) return
            withClient(server) { c ->
                for (id in batch) {
                    try {
                        store.saveArticle(server.id, id, c.raw(id), System.currentTimeMillis())
                    } catch (e: NntpException) {
                        if (e.code != 430 && e.code != 423) throw e
                        goneArticles += server.id to id
                    }
                }
            }
        }
    }

    /** Devuelve false si queda para cuando haya Wi-Fi. */
    suspend fun setWhole(server: Server, group: String, on: Boolean): Boolean {
        io { store.setWhole(server.id, group, on) }
        changed()
        if (on) scope.launch { runCatching { downloadWhole(server, group) } }
        return !on || mayDownload()
    }

    suspend fun setNotify(serverId: Long, group: String, on: Boolean) {
        io { store.setNotify(serverId, group, on) }
        changed()
    }

    // ------------------------------------------------------------------ avisos

    /** Lo nuevo de un grupo o canal que todavía no se avisó. */
    class Fresh(val group: GroupRow, val server: String?, val items: List<Overview>)

    /** Con la app a la vista no se avisa nada. */
    @Volatile
    var visible = false
        private set

    fun visible(on: Boolean) {
        visible = on
        if (!on) scope.launch(Dispatchers.IO) { markSeen() }
    }

    private fun watched(): List<Pair<Server?, GroupRow>> =
        store.servers().filter { it.security != null }.flatMap { s -> newsrc(s.id).subscribed.map { s to GroupRow(s.id, it) } } +
            store.feeds().map { null to it.row() }

    /** Anota que todo lo que hay ya se avisó. Si quedó vacío se conserva el número, salvo que nunca haya habido uno. */
    private fun advance(g: GroupRow, seen: Long?): Long {
        val max = store.maxNumber(g.serverId, g.name)
        if (max != seen && (max > 0 || seen == null)) store.setSeen(g.serverId, g.name, max)
        return max
    }

    /** Lo que llegó mientras se miraba la app cuenta como avisado. */
    private fun markSeen() {
        for ((_, g) in watched()) advance(g, store.seen(g.serverId, g.name))
    }

    /** La revisión de fondo: baja lo nuevo de todos y devuelve lo que hay que avisar. */
    suspend fun check(): List<Fresh> {
        coroutineScope {
            io { store.servers() }.filter { it.security != null }.forEach { s -> launch { refresh(s).join() } }
            launch { refreshFeeds().join() }
        }
        if (visible) return emptyList()
        return io {
            watched().mapNotNull { (s, g) ->
                val seen = store.seen(g.serverId, g.name)
                val max = advance(g, seen)
                if (seen == null || max <= seen || g.name in store.silent(g.serverId)) return@mapNotNull null
                val all = store.overviews(g.serverId, g.name).filter { it.number > seen }
                val unread = newsrc(g.serverId).unread(g.name, all.map { it.number }).toSet()
                all.filter { it.number in unread }.ifEmpty { null }?.let { Fresh(g, s?.name, it.sortedByDescending { o -> o.date }) }
            }
        }
    }

    // ----------------------------------------------------------- enlaces news:

    /** Dónde está el mensaje de un enlace: servidor y grupo. Si no está bajado, se busca en los servidores. */
    suspend fun locate(messageId: String, host: String?): Pair<Long, String>? {
        val all = io { store.servers() }.filter { host == null || it.host.equals(host, ignoreCase = true) }
        for (s in all) io { store.groupOf(s.id, messageId) }?.let { return s.id to it }
        var failure: IOException? = null
        for (s in all.filter { it.security != null }) {
            val a = try {
                article(s, s.id, messageId)
            } catch (e: IOException) {
                if (e !is NntpException) failure = e
                continue
            }
            val groups = a.newsgroups
            val g = groups.firstOrNull { newsrc(s.id).isSubscribed(it) } ?: groups.firstOrNull() ?: continue
            // Con los encabezados del grupo se arma el tema; si ya no están, se muestra el mensaje solo.
            runCatching { syncGroup(s, g) }
            return s.id to g
        }
        failure?.let { throw it }
        return null
    }

    private fun editNow(serverId: Long, block: (Newsrc) -> Unit) {
        val n = newsrc(serverId)
        synchronized(n) {
            block(n)
            store.saveNewsrc(serverId, n.toString())
        }
    }

    /** Busca mensajes nuevos en todos los grupos suscriptos, sin apilar pedidos. */
    fun refresh(server: Server): Job = jobs.compute(server.id) { _, old ->
        old?.takeIf { it.isActive } ?: scope.launch { sync(server) }
    }!!

    fun refreshAll() {
        _servers.value.orEmpty().filter { it.security != null }.forEach { refresh(it) }
        refreshFeeds()
    }

    suspend fun sync(server: Server): Int {
        _states.update { it + (server.id to SyncState.Syncing) }
        var total = 0
        var failure: Exception? = null
        try {
            if (io { !store.hasGroupList(server.id) }) refreshGroupList(server)
            for (g in io { newsrc(server.id).subscribed }) {
                try {
                    total += syncGroup(server, g)
                    if (g in io { store.whole(server.id) } && mayDownload()) downloadWhole(server, g)
                } catch (e: NntpException) {
                    // Un grupo que ya no existe no frena a los demás.
                    if (e.code != 411) throw e
                    failure = e
                }
            }
        } catch (e: IOException) {
            failure = e
        } finally {
            val f = failure
            _states.update { if (f == null) it - server.id else it + (server.id to SyncState.Failed(f)) }
        }
        return total
    }

    // ------------------------------------------------------------------- temas

    suspend fun topics(serverId: Long, group: String): List<TopicRow> {
        val ov = io { store.overviews(serverId, group) }
        return withContext(Dispatchers.Default) {
            val n = newsrc(serverId)
            Threader.build(ov).map { t -> TopicRow(t, n.unread(group, t.tree.map { it.overview.number })) }
        }
    }

    /** El tema donde está [messageId], aunque haya cambiado de raíz. */
    suspend fun topic(serverId: Long, group: String, messageId: String): TopicRow? =
        topics(serverId, group).firstOrNull { t -> t.topic.rootId == messageId || messageId in t.topic.messageIds } ?: alone(serverId, messageId)

    /** Un mensaje que está bajado pero ya no figura en el grupo. */
    private suspend fun alone(serverId: Long, messageId: String): TopicRow? {
        val a = ArticleParser.parse(io { store.article(serverId, messageId) } ?: return null)
        val o = Overview(0, a.subject, a.from, a.date, messageId, a.references, 0, 0)
        return Threader.build(listOf(o)).firstOrNull()?.let { TopicRow(it, emptyList()) }
    }

    suspend fun mark(serverId: Long, group: String, numbers: Collection<Long>, read: Boolean) {
        if (numbers.isNotEmpty()) editNewsrc(serverId) { n -> numbers.forEach { n.mark(group, it, read = read) } }
    }

    suspend fun markAllRead(serverId: Long, group: String) {
        editNewsrc(serverId) { it.mark(group, 1, store.maxNumber(serverId, group)) }
    }

    // --------------------------------------------------------------- artículos

    /** De la copia local, o del servidor (y queda guardado). */
    suspend fun article(server: Server?, serverId: Long, messageId: String): Article {
        val now = System.currentTimeMillis()
        val saved = io { store.article(serverId, messageId)?.also { store.touchArticle(serverId, messageId, now) } }
        val raw = saved ?: withClient(server ?: throw NntpException(430, "Not downloaded")) { c -> c.raw(messageId) }
            .also { io { store.saveArticle(serverId, messageId, it, now) } }
        return withContext(Dispatchers.Default) { ArticleParser.parse(raw) }
    }

    /** Publica [raw], con su Message-ID [id]. [retry] es si ya se había intentado con el mismo. */
    suspend fun post(server: Server, raw: String, id: String, retry: Boolean) {
        val slot = slots.getOrPut(server.id) { Slot() }
        slot.mutex.withLock {
            io {
                // Acá no se reintenta a ciegas: Posting se fija antes si llegó.
                fun fresh() = open(server).also { slot.client = it }
                Posting.send(slot.client?.takeIf { it.isConnected } ?: fresh(), raw, id, retry) {
                    slot.client?.close()
                    slot.client = null
                    fresh()
                }
            }
        }
    }

    // --------------------------------------------------------------- borradores

    private val draftLock = Mutex()

    suspend fun drafts(): List<Draft> = io { store.drafts() }

    suspend fun draft(serverId: Long, group: String, replyTo: String): Draft? =
        drafts().firstOrNull { it.serverId == serverId && it.group == group && it.replyTo == replyTo }

    suspend fun saveDraft(d: Draft) {
        draftLock.withLock { io { store.saveDraft(d.copy(updated = System.currentTimeMillis())) } }
        changed()
    }

    suspend fun deleteDraft(d: Draft) {
        draftLock.withLock { io { store.deleteDraft(d) } }
        changed()
    }

    // -------------------------------------------------------------------- buscar

    /** Los mensajes de un grupo que tienen [query] en el texto, entre los que están bajados. */
    suspend fun textHits(serverId: Long, group: String, query: String): Set<String> = io {
        val q = Fold.fold(query.trim())
        store.overviews(serverId, group).filterTo(ArrayList()) {
            currentCoroutineContext().ensureActive()
            matchesText(serverId, it, q)
        }.mapTo(HashSet()) { it.messageId }
    }

    private fun matchesText(serverId: Long, o: Overview, q: String): Boolean {
        // Sin bajar: al menos el asunto.
        if (q in Fold.fold(o.subject)) return true
        val raw = store.article(serverId, o.messageId) ?: return false
        return q in Fold.fold(ArticleParser.parse(raw).body)
    }

    /** En todos los grupos suscriptos, solo en lo que ya está bajado. */
    fun search(query: String, field: SearchField, targets: List<GroupRow>): Flow<SearchProgress> = flow {
        val q = Fold.fold(query.trim())
        val hits = ArrayList<SearchHit>()
        if (q.isNotEmpty()) {
            for ((i, g) in targets.withIndex()) {
                emit(SearchProgress(i, targets.size, hits.toList(), false))
                for (t in Threader.build(store.overviews(g.serverId, g.name))) {
                    currentCoroutineContext().ensureActive()
                    val n = t.tree.count { p ->
                        when (field) {
                            SearchField.SUBJECT -> q in Fold.fold(p.overview.subject)
                            SearchField.AUTHOR -> q in Fold.fold(p.overview.from)
                            SearchField.TEXT -> matchesText(g.serverId, p.overview, q)
                        }
                    }
                    if (n > 0) hits += SearchHit(g, t, n)
                    if (hits.size >= MAX_HITS) break
                }
                if (hits.size >= MAX_HITS) break
            }
        }
        emit(SearchProgress(targets.size, targets.size, hits.sortedByDescending { it.topic.lastDate }, true))
    }.flowOn(Dispatchers.IO)

    // -------------------------------------------------------------- servidores

    suspend fun saveServer(s: Server): Long {
        disconnect(s.id) // pudo cambiar la conexión
        val id = io { store.saveServer(s) }
        _states.update { it - id }
        reloadServers()
        changed()
        return id
    }

    suspend fun deleteServer(s: Server) {
        jobs.remove(s.id)?.cancel()
        disconnect(s.id)
        io { store.deleteServer(s.id) }
        newsrcs.remove(s.id)
        _states.update { it - s.id }
        reloadServers()
        changed()
    }

    /** Conecta, inicia sesión y corta. */
    suspend fun testConnection(s: Server): ConnectionTest = io {
        val c = open(s)
        try {
            ConnectionTest(c.postingAllowed, c.authenticated, c.security)
        } finally {
            c.close()
        }
    }

    private suspend fun disconnect(serverId: Long) {
        val slot = slots[serverId] ?: return
        slot.mutex.withLock {
            io {
                slot.client?.close()
                slot.client = null
            }
        }
    }

    fun closeAll() = scope.launch { slots.keys.toList().forEach { disconnect(it) } }

    fun cleanUp() = scope.launch(Dispatchers.IO) {
        val days = prefs.now.cacheDays
        if (days > 0) store.expireArticles(System.currentTimeMillis() - days * 86_400_000L)
    }

    // --------------------------------------------------------------- respaldos

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
    private fun confs(): Map<Long, ServerConf> = store.servers().associate { it.id to it.toConf(newsrc(it.id).toString(), store.whole(it.id).toList()) }

    /** «Exportar configuración» del escritorio, sin las contraseñas. */
    suspend fun exportConfig(): String = io {
        ConfigText.write(BuildConfig.VERSION_NAME, stamp(), confs().values.toList(), store.feeds().map { it.toConf() }, prefs.raw())
    }

    /** Suma un archivo de configuración a lo que hay: nunca borra nada. Devuelve cuántos agregó y cuántos puso al día. */
    suspend fun importConfig(c: ConfigText, withPrefs: Boolean): Pair<Int, Int> = io {
        var added = 0
        var updated = 0
        for (n in c.servers) {
            val old = store.servers().firstOrNull { it.toConf("", emptyList()).same(n) }
            val id = if (old == null) store.saveServer(n.toServer()) else {
                disconnect(old.id)
                store.saveServer(
                    n.toServer(old.id).copy(
                        host = old.host, password = n.password.ifEmpty { old.password }, acceptedCert = n.acceptedCert ?: old.acceptedCert,
                        // Un archivo viejo no puede dejar sin cifrar algo que ya va cifrado.
                        security = n.security ?: old.security,
                    ),
                )
            }
            if (old == null) added++ else updated++
            editNow(id) { it.merge(n.newsrc) }
            for (g in n.whole) store.setWhole(id, g, true)
        }
        for (n in c.feeds) {
            val old = store.feeds().firstOrNull { it.url.equals(n.url, ignoreCase = true) }
            if (old == null) {
                store.saveFeed(n.toRow(store.newFeedId()))
                added++
            } else {
                store.saveFeed(old.copy(title = if (n.titleAuto) old.title else n.title, titleAuto = old.titleAuto && n.titleAuto, site = old.site.ifEmpty { n.site }))
                updated++
            }
        }
        if (withPrefs) prefs.merge(KeyFile().also { c.copyPrefs(it) })
        added to updated
    }.also {
        reloadServers()
        changed()
        refreshAll()
    }

    /** «Exportar todo» del escritorio: cifrado con [passphrase]. */
    suspend fun exportAll(out: OutputStream, passphrase: String, withMessages: Boolean, progress: (Int) -> Unit) = io {
        val all = confs()
        val names = all.keys.withIndex().associate { (i, id) -> "servidor-${i + 1}" to id }
        FullBackup(names.mapValues { all.getValue(it.value) }, store.feeds().associate { it.id to it.toConf() }, newsrc(GroupRow.FEEDS).toString(), prefs.raw())
            .write(
                out, passphrase, BuildConfig.VERSION_NAME, stamp(), Build.MODEL,
                if (withMessages) store.Cache(names + (FullBackup.FEEDS to GroupRow.FEEDS)) else null, progress,
            )
    }

    private val staging = File(context.cacheDir, "importar")
    private val previousDir = File(context.filesDir, "anterior")
    private val previousDb = File(previousDir, "otternews.db")
    private val previousConf = File(previousDir, "otternews.conf")

    /** Abre un respaldo sin tocar nada de lo que hay. */
    suspend fun openAll(input: InputStream, passphrase: String, progress: (Int) -> Unit): FullBackup.Opened = io {
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            FullBackup.open(input, staging, passphrase, progress)
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    fun forgetOpened() {
        scope.launch(Dispatchers.IO) { staging.deleteRecursively() }
    }

    /** Reemplaza todo por el respaldo, y aparta lo que había. */
    suspend fun applyAll(b: FullBackup.Opened, progress: (Int) -> Unit) = replacing {
        store.replaceAll(b, progress)
        prefs.merge(b.backup.prefs, replace = true)
        staging.deleteRecursively()
    }

    /** Cuándo se apartó lo que había antes de importar, o null si no hay nada. */
    suspend fun previous(): Long? = io { previousDb.takeIf { it.isFile }?.lastModified() }

    /** Vuelve a lo que había antes; lo de ahora pasa a ser lo apartado. */
    suspend fun restorePrevious() {
        val from = File(context.cacheDir, "volver.db")
        val conf = File(context.cacheDir, "volver.conf")
        replacing {
            previousDb.copyTo(from, overwrite = true)
            if (previousConf.isFile) previousConf.copyTo(conf, overwrite = true)
            store.restoreFrom(from)
            prefs.merge(KeyFile.load(conf), replace = true)
        }
        from.delete()
        conf.delete()
    }

    suspend fun forgetPrevious() = io { previousDir.deleteRecursively() }

    private suspend fun replacing(block: suspend () -> Unit) {
        jobs.values.toList().forEach { it.cancelAndJoin() }
        slots.keys.toList().forEach { disconnect(it) }
        io {
            val aside = File(context.filesDir, "anterior.nuevo")
            aside.deleteRecursively()
            aside.mkdirs()
            val had = store.servers().isNotEmpty() || store.feeds().isNotEmpty()
            if (had) {
                store.copyTo(File(aside, previousDb.name))
                prefs.raw().save(File(aside, previousConf.name))
            }
            try {
                block()
            } catch (e: Exception) {
                aside.deleteRecursively()
                throw e
            }
            if (had) {
                previousDir.deleteRecursively()
                aside.renameTo(previousDir)
            } else {
                aside.deleteRecursively()
            }
        }
        newsrcs.clear()
        lastSync.clear()
        _states.value = emptyMap()
        _feedErrors.value = emptyMap()
        reloadServers()
        changed()
    }

    // ----------------------------------------------------------------- conexión

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> withClient(server: Server, block: (NntpClient) -> T): T {
        val slot = slots.getOrPut(server.id) { Slot() }
        return slot.mutex.withLock { io { runWithRetry(slot, server, block) } }
    }

    /** Si la conexión guardada ya se había cortado, se conecta de nuevo una sola vez. */
    private fun <T> runWithRetry(slot: Slot, server: Server, block: (NntpClient) -> T): T {
        slot.client?.takeIf { it.isConnected }?.let { old ->
            try {
                return block(old)
            } catch (e: NntpException) {
                throw e
            } catch (_: IOException) {
                old.close()
            }
        }
        slot.client = null
        val c = open(server)
        slot.client = c
        if (c.security != server.security) {
            store.setSecurity(server.id, c.security)
            scope.launch { reloadServers() }
        }
        return try {
            block(c)
        } catch (e: IOException) {
            if (e !is NntpException) {
                c.close()
                slot.client = null
            }
            throw e
        }
    }

    private fun open(s: Server): NntpClient {
        val security = s.security ?: throw UnencryptedServerException(s.name)
        val c = NntpClient(s.host.trim(), s.port, security, s.acceptedCert, log, s.name)
        if (s.username.isNotBlank()) c.credentials = s.username to s.password
        try {
            c.connect()
            if (s.username.isNotBlank()) c.authenticate(s.username, s.password)
        } catch (e: IOException) {
            c.close()
            throw e
        }
        return c
    }

    private companion object {
        const val CHUNK = 500L
        const val BATCH = 20
        const val MAX_HITS = 2000
        const val SYNC_INTERVAL_MS = 5 * 60 * 1000L
    }
}
