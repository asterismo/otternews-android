/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Security
import io.github.asterismo.otternews.news.UntrustedCertificateException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** La revisión de fondo, los avisos, los grupos enteros y los enlaces, contra el servidor de juguete. */
@RunWith(AndroidJUnit4::class)
class AvisosTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OtterApp
    private val repo = app.repo
    private val group = "tilde.programacion"

    @Before
    @After
    fun vaciar() = runBlocking {
        for (s in repo.store.servers()) repo.deleteServer(s)
        CheckWorker.clear(app)
        repo.visible(false)
        repo.prefs.set(repo.prefs.now.copy(wifiOnly = true))
    }

    private suspend fun connect(): Server {
        val at = InstrumentationRegistry.getArguments().getString("servidor")
        assumeTrue("Sin servidor de prueba", at != null)
        val (host, port) = at!!.split(':')
        val s = Server(0, "Nutria", host, port.toInt(), Security.STARTTLS)
        val print = try {
            repo.testConnection(s)
            null
        } catch (e: UntrustedCertificateException) {
            e.fingerprint
        }
        val id = repo.saveServer(s.copy(acceptedCert = print))
        repo.setSubscribed(id, group, true)
        return repo.store.servers().single()
    }

    @Test
    fun avisaSoloLoNuevo() = runBlocking {
        val s = connect()
        assertEquals("La primera vez no se avisa", 0, repo.check().size)
        val last = repo.store.maxNumber(s.id, group)
        assertTrue(last > 1)
        assertEquals(last, repo.store.seen(s.id, group))

        repo.store.setSeen(s.id, group, last - 1)
        val fresh = repo.check().single()
        assertEquals(group to listOf(last), fresh.group.name to fresh.items.map { it.number })
        assertEquals("No se repite", 0, repo.check().size)

        CheckWorker.show(app, fresh)
        val manager = app.getSystemService(NotificationManager::class.java)
        withTimeout(10_000) { while (manager.activeNotifications.isEmpty()) delay(100) }
        assertEquals("${s.id}/$group", manager.activeNotifications.single().tag)

        repo.setNotify(s.id, group, false)
        repo.store.setSeen(s.id, group, last - 1)
        assertEquals("Silenciado", 0, repo.check().size)
        repo.setNotify(s.id, group, true)
        repo.mark(s.id, group, listOf(last), true)
        repo.store.setSeen(s.id, group, last - 1)
        assertEquals("Ya leído", 0, repo.check().size)
    }

    @Test
    fun grupoEnteroYEnlaces() = runBlocking {
        val s = connect()
        repo.syncGroup(s, group)
        val missing = repo.store.missingArticles(s.id, group)
        assertTrue(missing.isNotEmpty())
        repo.prefs.set(repo.prefs.now.copy(wifiOnly = false))
        assertTrue(repo.setWhole(s, group, true))
        withTimeout(30_000) { while (repo.store.missingArticles(s.id, group).isNotEmpty()) delay(200) }
        // Los de un grupo entero no vencen.
        repo.store.expireArticles(Long.MAX_VALUE)
        assertEquals(0, repo.store.missingArticles(s.id, group).size)
        repo.setWhole(s, group, false)
        repo.store.expireArticles(Long.MAX_VALUE)
        assertEquals(missing.size, repo.store.missingArticles(s.id, group).size)

        assertEquals(s.id to group, repo.locate(missing.first(), null))
        // Sin la copia local hay que preguntarle al servidor.
        repo.deleteServer(s)
        val again = connect()
        val (id, where) = repo.locate(missing.first(), again.host)!!
        assertEquals(again.id, id)
        assertTrue(repo.topic(id, where, missing.first()) != null)
        assertNull(repo.locate("<no-existe@nutria.test>", null))
    }
}
