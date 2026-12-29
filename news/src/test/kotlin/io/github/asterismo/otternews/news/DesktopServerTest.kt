/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Contra el servidor de juguete de OtterNews de escritorio (tests/fake-nntpd). */
class DesktopServerTest {
    private val port = System.getenv("NNTPD_PORT")?.toIntOrNull()

    private fun <T> connected(block: (NntpClient) -> T): T {
        assumeTrue("Falta NNTPD_PORT", port != null)
        return connect(port!!, Security.STARTTLS).use(block)
    }

    /** El certificado es autofirmado y de otro nombre: se acepta por la huella, como hace la persona. */
    private fun connect(port: Int, security: Security): NntpClient {
        val asked = NntpClient("127.0.0.1", port, security, probeTimeoutMs = 1_000)
        val rejected = assertThrows(UntrustedCertificateException::class.java) { asked.connect() }
        assertEquals(setOf(CertProblem.UNTRUSTED, CertProblem.WRONG_NAME), rejected.problems)
        return NntpClient("127.0.0.1", port, security, rejected.fingerprint, probeTimeoutMs = 1_000).also { it.connect() }
    }

    private fun overviews(c: NntpClient, group: String): List<Overview> =
        c.group(group).let { c.overview(it.low, it.high) }

    @Test
    fun `cambia entre TLS y STARTTLS segun el puerto`() {
        assumeTrue("Falta NNTPD_PORT", port != null)
        connect(port!!, Security.TLS).use { assertEquals(Security.STARTTLS, it.security) }
        val tls = port + 444
        connect(tls, Security.TLS).use { assertEquals(Security.TLS, it.security) }
        connect(tls, Security.STARTTLS).use {
            assertEquals(Security.TLS, it.security)
            assertTrue(it.listActive().isNotEmpty())
        }
    }

    @Test
    fun grupos() = connected { c ->
        val groups = c.listActive().associateBy { it.name }
        assertEquals("m", groups.getValue("tilde.anuncios").status)
        assertEquals(false, groups.getValue("tilde.solo-lectura").postingAllowed)
        assertEquals("C, GTK y otras herramientas", c.listNewsgroups()["tilde.programacion"])
    }

    @Test
    fun temas() = connected { c ->
        val topics = Threader.build(overviews(c, "tilde.astronomia"))
        val spica = topics.single { "Spica" in it.subject }
        // Incluye el que perdió las referencias.
        assertTrue(spica.messageIds.containsAll(listOf("<luna1@nutria.test>", "<luna4@nutria.test>", "<perdida@nutria.test>")))
        assertTrue(topics.any { it.subject == "¿Qué dobles miran esta temporada?" })
    }

    @Test
    fun mensajes() = connected { c ->
        val latin1 = c.article("<dobles1@nutria.test>")
        assertEquals("Martín Suárez", latin1.author)
        assertTrue(latin1.body, latin1.body.startsWith("Para el otoño: Alfa Centauri"))
        val flowed = c.article("<dobles2@nutria.test>").body
        assertTrue(flowed, "se separan sin problema a 150 aumentos" in flowed)
        val mixed = c.article("<dobles3@nutria.test>").body
        assertTrue(mixed, "Acá va un dibujo de Acrux" in mixed)
    }

    @Test
    fun publicar() = connected { c ->
        val parent = c.article("<c1@nutria.test>")
        val subject = Replies.subject(parent.subject)
        c.post(
            PostBuilder.build(
                Identity("Zoe Ñandú", "zoe@nutria.test"), Replies.newsgroups(parent, "tilde.programacion"), subject,
                "¡Todavía sí!\n.una línea con punto", Replies.references(parent),
            ),
        )
        val mine = overviews(c, "tilde.programacion").last()
        assertEquals("Zoe Ñandú", mine.author)
        assertEquals(listOf("<c1@nutria.test>"), mine.references)
        assertEquals("¡Todavía sí!\n.una línea con punto", c.article(mine.messageId).body.trim())
    }
}
