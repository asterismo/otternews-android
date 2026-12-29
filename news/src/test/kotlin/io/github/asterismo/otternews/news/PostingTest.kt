/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostingTest {
    private val id = Posting.messageId("ana@tilde.test")
    private val raw = PostBuilder.build(
        Identity("Ana", "ana@tilde.test"), listOf("tilde.test"), "Hola", "Texto",
        followupTo = listOf("tilde.meta"), messageId = id,
    )

    private fun send(server: FakeNntpServer, retry: Boolean = false) {
        val open = ArrayList<NntpClient>()
        fun connect() = NntpClient("localhost", server.port, Security.STARTTLS, trust = FakeNntpServer.trust).also { open += it; it.connect() }
        try {
            Posting.send(connect(), raw, id, retry) { connect() }
        } finally {
            open.forEach { it.close() }
        }
    }

    @Test
    fun unCorteNoPublicaDosVeces() {
        for (kept in listOf(true, false)) FakeNntpServer(emptyList(), requireAuthForPost = false, dropAfterPost = kept).use { s ->
            send(s)
            assertEquals(1, s.posted.size)
            send(s, retry = true)
            send(s) // sin saber que ya se había intentado: el servidor dice «repetido»
            assertEquals(1, s.posted.size)
        }
    }

    @Test
    fun encabezados() {
        val a = ArticleParser.parse(raw.toByteArray())
        assertEquals(id, a.messageId)
        assertEquals(listOf("tilde.meta"), a.followupTo)
        assertTrue(id, Regex("<[a-z0-9]{24}@tilde\\.test>").matches(id))
        assertNotEquals(id, Posting.messageId("ana@tilde.test"))
        assertTrue(Posting.messageId("ana").endsWith("@otternews.invalid>"))
    }

    @Test
    fun corteDeRenglones() {
        val words = List(40) { "palabra" }.joinToString(" ")
        val w = Posting.wrap("$words\n> $words\n-- \n$words").split('\n')
        assertEquals("> $words", w.first { it.startsWith(">") })
        assertEquals(words, w.last())
        val own = w.takeWhile { !it.startsWith(">") }
        assertTrue(own.all { it.length <= 72 })
        assertEquals(words, own.joinToString(" "))
        val url = "https://" + "x".repeat(100)
        assertEquals("ver\n$url\nfin", Posting.wrap("ver $url fin"))
    }

    @Test
    fun textoPropio() {
        assertFalse(Posting.hasOwnText("Ana wrote:\n> hola\n\n"))
        assertFalse(Posting.hasOwnText("Ana escribió:\n> hola"))
        assertTrue(Posting.hasOwnText("Ana wrote:\n> hola\n\nchau"))
        assertEquals(listOf("a.b", "c.d"), Posting.groups("a.b, c.d ,a.b"))
    }

    @Test
    fun correoAlAutor() {
        fun a(h: String) = ArticleParser.parse("$h\nSubject: Té & café\n\nhola + chau\n".toByteArray())
        val m = Posting.mailto(a("From: Ana <ana+x@tilde.test>"))!!
        assertTrue(m, m.startsWith("mailto:ana%2Bx@tilde.test?subject=Re%3A%20T%C3%A9%20%26%20caf%C3%A9&body=Ana%20wrote%3A%0D%0A%3E%20hola%20%2B%20chau"))
        assertTrue(Posting.mailto(a("From: a@b.c\nReply-To: Otra <o@d.e>"))!!.startsWith("mailto:o@d.e?"))
        assertNull(Posting.mailto(a("From: Nadie <nadie@x.invalid>")))
    }
}
