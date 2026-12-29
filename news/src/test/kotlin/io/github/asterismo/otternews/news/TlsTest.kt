/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread

class TlsTest {
    private val log = NetLog()

    private fun client(s: FakeNntpServer, security: Security, host: String = "localhost", accepted: String? = null, known: Boolean = true) =
        NntpClient(
            host, s.port, security, accepted, log, "prueba", timeoutMs = 5_000, probeTimeoutMs = 700,
            trust = if (known) FakeNntpServer.trust else Tls.systemTrust(),
        )

    @Test
    fun `TLS directo`(): Unit = FakeNntpServer(emptyList(), security = Security.TLS).use { s ->
        client(s, Security.TLS).use { it.connect(); assertEquals(2, it.listActive().size) }
    }

    @Test
    fun `TLS elegido en un puerto con STARTTLS`(): Unit = FakeNntpServer(emptyList()).use { s ->
        client(s, Security.TLS).use { it.connect(); assertEquals(Security.STARTTLS, it.security) }
    }

    @Test
    fun `STARTTLS elegido en un puerto de TLS directo`(): Unit = FakeNntpServer(emptyList(), security = Security.TLS).use { s ->
        client(s, Security.STARTTLS).use { it.connect(); assertEquals(Security.TLS, it.security) }
    }

    @Test
    fun `nunca sigue sin cifrar ni manda la contrasena`(): Unit = FakeNntpServer(emptyList(), offerStartTls = false).use { s ->
        for (security in Security.entries) {
            val c = client(s, security).apply { credentials = "ana" to "secreto" }
            assertThrows(NoEncryptionException::class.java) { c.connect() }
            assertFalse(c.isConnected)
        }
        assertTrue(s.commands.none { it.startsWith("AUTHINFO") })
    }

    @Test
    fun `certificado desconocido`(): Unit = FakeNntpServer(emptyList()).use { s ->
        val e = assertThrows(UntrustedCertificateException::class.java) { client(s, Security.STARTTLS, known = false).connect() }
        assertEquals(setOf(CertProblem.UNTRUSTED), e.problems)
        assertEquals(FakeNntpServer.fingerprint, e.fingerprint)
        client(s, Security.STARTTLS, accepted = e.fingerprint, known = false).use { it.connect() }
        assertThrows(UntrustedCertificateException::class.java) {
            client(s, Security.STARTTLS, accepted = "00".repeat(32), known = false).connect()
        }
    }

    @Test
    fun `certificado de otro nombre`(): Unit = FakeNntpServer(emptyList(), security = Security.TLS).use { s ->
        val e = assertThrows(UntrustedCertificateException::class.java) { client(s, Security.TLS, host = "127.0.0.1").connect() }
        assertEquals(setOf(CertProblem.WRONG_NAME), e.problems)
    }

    @Test
    fun `descarta lo que se inyecte antes de cifrar`(): Unit = FakeNntpServer(emptyList(), inject = "101 falso\r\nINYECTADO\r\n.").use { s ->
        // Los bytes de más rompen la negociación o se descartan, pero nunca se toman por buenos.
        val c = client(s, Security.STARTTLS)
        runCatching { c.connect() }
        assertFalse("INYECTADO" in c.capabilities)
        c.close()
    }

    @Test
    fun `un salto de linea no agrega comandos`(): Unit = FakeNntpServer(emptyList()).use { s ->
        client(s, Security.STARTTLS).use { c ->
            c.connect()
            assertThrows(IOException::class.java) { c.authenticate("ana\r\nPOST", "x") }
            assertThrows(IllegalArgumentException::class.java) { c.group("a\r\nPOST") }
        }
        assertFalse("POST" in s.commands)
    }

    @Test
    fun `un puerto que no es de noticias`() {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                while (true) runCatching { server.accept().use { it.getOutputStream().write("SSH-2.0-nada\r\n".toByteArray()) } }.getOrNull() ?: break
            }
            for (security in Security.entries) {
                assertThrows(IOException::class.java) {
                    NntpClient("localhost", server.localPort, security, timeoutMs = 2_000, probeTimeoutMs = 500).connect()
                }
            }
        }
    }

    @Test
    fun `el registro no guarda credenciales ni mensajes`(): Unit = FakeNntpServer(listOf("Message-ID: <1@a>\nSubject: x\n\nTexto privado")).use { s ->
        client(s, Security.STARTTLS).use { c ->
            c.connect()
            c.authenticate("ana", "secreto")
            c.article("<1@a>")
            c.post("Subject: y\n\nOtro privado")
        }
        val texts = log.since().map { it.text }
        assertTrue("AUTHINFO PASS ${NetLog.MASK}" in texts)
        assertTrue(texts.none { "secreto" in it || "ana" in it || "privado" in it })
        assertTrue(texts.any { it.endsWith("bytes]") })
    }

    @Test
    fun `el registro guarda solo las ultimas lineas`() {
        val short = NetLog(maxLines = 3)
        for (i in 1..5) short.info("x", "NNTP", "linea $i")
        assertEquals(listOf("linea 3", "linea 4", "linea 5"), short.since().map { it.text })
    }
}
