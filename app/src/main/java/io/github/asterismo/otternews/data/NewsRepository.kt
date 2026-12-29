/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.data

import io.github.asterismo.otternews.news.Article
import io.github.asterismo.otternews.news.NetLog
import io.github.asterismo.otternews.news.NntpClient
import io.github.asterismo.otternews.news.NntpException
import io.github.asterismo.otternews.news.Overview
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.news.Threader
import io.github.asterismo.otternews.news.Topic
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ConnectionTest(val postingAllowed: Boolean, val authenticated: Boolean, val security: Security)

/** El servidor vino configurado sin cifrar y todavía no se eligió cómo cifrarlo. */
class UnencryptedServerException(name: String) : IOException("$name is not encrypted")

/**
 * Talks to the servers and keeps the local cache up to date.
 * One connection per server, used by one coroutine at a time.
 */
class NewsRepository(val store: Store) {

    /** Lo que se habló con los servidores, sin contraseñas ni mensajes. Vive solo en memoria. */
    val log = NetLog()

    /** Un servidor lento no frena a los demás: cada uno tiene su turno. */
    private class Slot {
        val mutex = Mutex()
        var client: NntpClient? = null
    }

    private val slots = ConcurrentHashMap<Long, Slot>()

    private fun slot(id: Long): Slot = slots.getOrPut(id) { Slot() }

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
    suspend fun testConnection(s: Server): ConnectionTest = io {
        val c = open(s)
        try {
            ConnectionTest(c.postingAllowed, c.authenticated, c.security)
        } finally {
            c.close()
        }
    }

    suspend fun disconnect(serverId: Long) {
        val slot = slots[serverId] ?: return
        slot.mutex.withLock {
            io {
                slot.client?.close()
                slot.client = null
            }
        }
    }

    suspend fun closeAll() = slots.keys.toList().forEach { disconnect(it) }

    // ---------------------------------------------------------------- internals

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> withClient(server: Server, block: (NntpClient) -> T): T {
        val slot = slot(server.id)
        return slot.mutex.withLock { io { runWithRetry(slot, server, block) } }
    }

    /** Run [block]; if the connection had gone stale, reconnect once and retry. */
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
        if (server.id != 0L && c.security != server.security) store.setSecurity(server.id, c.security)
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
    }
}
