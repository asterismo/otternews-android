/*
 * TildeNews — Usenet for the tildeverse
 * Copyright (C) 2026 Santiago Roland
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.tildenews.data

import io.github.asterismo.tildenews.nntp.Article
import io.github.asterismo.tildenews.nntp.NntpClient
import io.github.asterismo.tildenews.nntp.NntpException
import io.github.asterismo.tildenews.nntp.Overview
import io.github.asterismo.tildenews.nntp.Threader
import io.github.asterismo.tildenews.nntp.Topic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Talks to the servers and keeps the local cache up to date.
 * One connection per server, used by one coroutine at a time.
 */
class NewsRepository(val store: Store) {

    private val clients = HashMap<Long, NntpClient>()
    private val mutex = Mutex()

    /** How many articles to fetch the first time a group is opened. */
    var initialArticles = 300

    // ------------------------------------------------------------------ groups

    suspend fun refreshGroupList(server: Server) {
        val (active, descriptions) = withClient(server) { c -> c.listActive() to c.listNewsgroups() }
        io { store.replaceGroupList(server.id, active, descriptions) }
    }

    suspend fun groups(server: Server, subscribedOnly: Boolean): List<GroupRow> =
        io { store.groups(server.id, subscribedOnly) }

    suspend fun hasGroupList(server: Server): Boolean = io { store.hasGroupList(server.id) }

    suspend fun setSubscribed(server: Server, group: String, subscribed: Boolean) =
        io { store.setSubscribed(server.id, group, subscribed) }

    /** Fetch new overview lines for [group]. Returns how many new articles arrived. */
    suspend fun syncGroup(server: Server, group: String): Int {
        val cached = io { store.maxNumber(server.id, group) }
        val fetched = withClient(server) { c ->
            val status = c.group(group)
            val from = if (cached > 0) maxOf(cached + 1, status.low) else maxOf(status.low, status.high - initialArticles + 1)
            val all = ArrayList<Overview>()
            var lo = from
            while (lo <= status.high) {
                val hi = minOf(lo + CHUNK - 1, status.high)
                all += c.overview(lo, hi)
                lo = hi + 1
            }
            status.low to all
        }
        io {
            store.insertOverviews(server.id, group, fetched.second)
            store.expireBelow(server.id, group, fetched.first)
        }
        return fetched.second.size
    }

    suspend fun syncSubscribed(server: Server): Int {
        var total = 0
        for (g in groups(server, subscribedOnly = true)) total += syncGroup(server, g.name)
        return total
    }

    // ------------------------------------------------------------------ topics

    suspend fun topics(server: Server, group: String): List<Topic> {
        val ov = io { store.overviews(server.id, group) }
        return withContext(Dispatchers.Default) { Threader.build(ov) }
    }

    suspend fun searchBodies(server: Server, query: String): Set<String> =
        io { store.searchBodies(server.id, query) }

    suspend fun readIds(server: Server): Set<String> = io { store.readIds(server.id) }

    suspend fun markRead(server: Server, ids: Collection<String>) = io { store.markRead(server.id, ids) }

    // ---------------------------------------------------------------- articles

    /** Article from the cache, or from the server (then cached). */
    suspend fun article(server: Server, messageId: String): Article {
        io { store.article(server.id, messageId) }?.let { return it }
        val a = withClient(server) { c -> c.article(messageId) }
        io { store.saveArticle(server.id, messageId, a) }
        return a
    }

    suspend fun post(server: Server, raw: String) {
        withClient(server) { c -> c.post(raw) }
    }

    // ----------------------------------------------------------------- servers

    suspend fun servers(): List<Server> = io { store.servers() }

    suspend fun saveServer(s: Server): Long {
        disconnect(s.id) // settings may have changed
        return io { store.saveServer(s) }
    }

    suspend fun deleteServer(s: Server) {
        disconnect(s.id)
        io { store.deleteServer(s.id) }
    }

    /** Connect, authenticate and disconnect: for the "test connection" button. */
    suspend fun testConnection(s: Server): String = io {
        val c = open(s)
        try {
            buildString {
                append(if (c.postingAllowed) "Posting allowed" else "Read only")
                if (c.authenticated) append(", authenticated")
                if (c.capabilities.isNotEmpty()) append("\n").append(c.capabilities.sorted().joinToString(" "))
            }
        } finally {
            c.close()
        }
    }

    suspend fun disconnect(serverId: Long) {
        mutex.withLock {
            withContext(Dispatchers.IO) { clients.remove(serverId)?.close() }
        }
    }

    suspend fun closeAll() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                clients.values.forEach { it.close() }
                clients.clear()
            }
        }
    }

    // ---------------------------------------------------------------- internals

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> withClient(server: Server, block: (NntpClient) -> T): T =
        mutex.withLock { withContext(Dispatchers.IO) { runWithRetry(server, block) } }

    /** Run [block]; if the connection had gone stale, reconnect once and retry. */
    private fun <T> runWithRetry(server: Server, block: (NntpClient) -> T): T {
        val first = client(server)
        return try {
            block(first)
        } catch (e: IOException) {
            if (e is NntpException) throw e
            clients.remove(server.id)?.close()
            block(client(server))
        }
    }

    private fun client(server: Server): NntpClient =
        clients[server.id]?.takeIf { it.isConnected } ?: open(server).also { clients[server.id] = it }

    private fun open(s: Server): NntpClient {
        val c = NntpClient(s.host.trim(), s.port, s.security)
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
    }
}
