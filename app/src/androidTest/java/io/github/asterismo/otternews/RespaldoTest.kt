/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.ConfigText
import io.github.asterismo.otternews.news.FeedEntries
import io.github.asterismo.otternews.news.FeedParser
import io.github.asterismo.otternews.news.Overview
import io.github.asterismo.otternews.news.Security
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Exportar, importar y volver atrás, con la base de datos de verdad. */
@RunWith(AndroidJUnit4::class)
class RespaldoTest {
    private val repo = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OtterApp).repo

    @Before
    @After
    fun vaciar() = runBlocking {
        for (s in repo.store.servers()) repo.deleteServer(s)
        for ((f, _) in repo.feeds()) repo.deleteFeed(f)
        repo.forgetPrevious()
        Unit
    }

    /** null en [Server.security]: así la prueba no se conecta a ningún lado. */
    private fun server(name: String) = Server(0, name, "$name.test", 563, null, "ana", "secreto de $name")

    private suspend fun fill() {
        val id = repo.saveServer(server("nutria"))
        repo.setSubscribed(id, "tilde.meta", true)
        repo.store.insertOverviews(id, "tilde.meta", (1L..3L).map { Overview(it, "Tema $it", "Ana", 1796648400000 + it * 1000, "<$it@nutria>", emptyList(), 1, 1) })
        repo.store.saveArticle(id, "<2@nutria>", "Message-ID: <2@nutria>\n\nTexto ñ\n".toByteArray(), 1796648400000)
        repo.mark(id, "tilde.meta", listOf(1, 2), true)
        repo.store.setWhole(id, "tilde.meta", true)
        repo.store.saveFeed(io.github.asterismo.otternews.data.FeedRow("canal-1", "Cielo", "https://cielo.invalid/rss"))
        val feed = FeedParser.parse("<rss><channel><title>Cielo</title><item><guid>uno</guid><title>Uno</title></item></channel></rss>", null)!!
        repo.store.addEntries("canal-1", FeedEntries.fresh("canal-1", feed, emptySet(), 0), setOf("uno"), 1796648400000)
    }

    private suspend fun check() {
        val h = repo.home().single()
        assertEquals("nutria", h.server.name)
        assertEquals("secreto de nutria", h.server.password)
        assertEquals(listOf("tilde.meta" to 1), h.groups.map { it.name to it.unread })
        assertEquals("Texto ñ", repo.article(null, h.server.id, "<2@nutria>").body)
        assertEquals(setOf("tilde.meta"), repo.store.whole(h.server.id))
        val (f, row) = repo.feeds().single()
        assertEquals("Cielo" to 1, f.title to row.unread)
        assertEquals(mapOf("uno" to 1L), repo.store.guids(f.id))
        assertEquals("Uno", repo.topics(GroupRow.FEEDS, f.id).single().topic.subject)
    }

    @Test
    fun todoDeIdaYDeVuelta() = runBlocking {
        fill()
        val out = ByteArrayOutputStream()
        repo.exportAll(out, "una clave ñ", true) {}
        vaciar()
        repo.saveServer(server("otro"))

        repo.applyAll(repo.openAll(ByteArrayInputStream(out.toByteArray()), "una clave ñ") {}) {}
        check()
        assertNotNull(repo.previous())
        repo.restorePrevious()
        assertEquals(listOf("otro" to "secreto de otro"), repo.home().map { it.server.name to it.server.password })
        repo.restorePrevious()
        check()
    }

    @Test
    fun laConfiguracionSeSuma() = runBlocking {
        fill()
        val text = repo.exportConfig()
        assertEquals(false, "secreto" in text)
        vaciar()
        val id = repo.saveServer(server("nutria").copy(security = Security.TLS, host = "NUTRIA.test", name = "viejo"))
        repo.saveServer(server("otro"))
        repo.mark(id, "tilde.meta", listOf(3), true)
        assertEquals(1 to 1, repo.importConfig(ConfigText.read(text)!!, false))
        val all = repo.store.servers()
        assertEquals(listOf("nutria", "otro"), all.map { it.name })
        // Ni pierde la contraseña ni vuelve a quedar sin cifrar.
        assertEquals("secreto de nutria" to Security.TLS, all[0].password to all[0].security)
        assertEquals("tilde.meta: 1-3\n", repo.home().first().let { repo.store.newsrc(it.server.id) })
        assertEquals("Cielo", repo.feeds().single().first.title)
        assertNull(repo.previous())
    }
}
