/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTest {

    private fun lines(s: String) = s.split('\n').map { it.toByteArray(Charsets.UTF_8) }

    @Test
    fun mimeWordsJoinSplitCharacters() {
        // "ñandú" with the two bytes of "ñ" split across two encoded words
        assertEquals("ñandú", MimeWords.decode("=?UTF-8?Q?=C3?= =?UTF-8?Q?=B1and=C3=BA?="))
        assertEquals("Hola José y Ana", MimeWords.decode("Hola =?ISO-8859-1?Q?Jos=E9?= y Ana"))
        assertEquals("plain", MimeWords.decode("plain"))
    }

    @Test
    fun mimeWordsRoundTrip() {
        val s = "Observación de Júpiter con un refractor de 80 mm f/15 — notas largas"
        val encoded = MimeWords.encode(s)
        assertNotEquals(s, encoded)
        assertTrue(encoded.lines().all { it.trim().length <= 75 })
        assertEquals(s, MimeWords.decode(encoded.replace("\n", "")))
    }

    @Test
    fun datesInUsenetFlavours() {
        val expected = Dates.parse("Mon, 7 Dec 2026 13:00:00 +0000")
        assertTrue(expected > 0)
        assertEquals(expected, Dates.parse("7 Dec 2026 10:00:00 -0300"))
        assertEquals(expected, Dates.parse("Mon,  7 Dec 2026 13:00:00 GMT"))
        assertEquals(expected, Dates.parse("Mon, 7 Dec 2026 13:00:00 +0000 (UTC)"))
        assertEquals(0L, Dates.parse("not a date"))
    }

    @Test
    fun displayNames() {
        assertEquals("Ana", Addresses.displayName("Ana <ana@x.org>"))
        assertEquals("Ana Pérez", Addresses.displayName("\"Ana Pérez\" <ana@x.org>"))
        assertEquals("Ana", Addresses.displayName("ana@x.org (Ana)"))
        assertEquals("ana", Addresses.displayName("ana@x.org"))
        assertEquals("\"Ana (tilde)\" <ana@x.org>", Addresses.format("Ana (tilde)", "ana@x.org"))
    }

    @Test
    fun flowedText() {
        val text = "This is a long \nflowed paragraph.\n> quoted \n> continues\n-- \nsig"
        assertEquals("This is a long flowed paragraph.\n> quoted continues\n-- \nsig", Flowed.unflow(text, delsp = false))
    }

    @Test
    fun multipartPicksPlainText() {
        val a = ArticleParser.parse(lines(
            """
            From: x@y
            Subject: test
            Content-Type: multipart/alternative; boundary="BB"

            preamble
            --BB
            Content-Type: text/plain; charset=ISO-8859-1
            Content-Transfer-Encoding: quoted-printable

            Ol=E1
            --BB
            Content-Type: text/html

            <p>Olá</p>
            --BB--
            """.trimIndent()
        ))
        assertEquals("Olá", a.body)
    }

    @Test
    fun foldedHeaders() {
        val a = ArticleParser.parse(lines("Subject: a very\n long subject\nReferences: <1@a>\n <2@a>\n\nbody"))
        assertEquals("a very long subject", a.subject)
        assertEquals(listOf("<1@a>", "<2@a>"), a.references)
        assertEquals("body", a.body)
    }

    @Test
    fun bodySegments() {
        val seg = BodySegments.split("Ana wrote:\n> one\n> two\n\nMy answer.\n\n-- \nmy sig")
        assertEquals(
            listOf(BodySegments.Kind.TEXT, BodySegments.Kind.QUOTE, BodySegments.Kind.TEXT, BodySegments.Kind.SIGNATURE),
            seg.map { it.kind },
        )
        assertEquals("My answer.", seg[2].text)
    }

    @Test
    fun replyHelpers() {
        val parent = ArticleParser.parse(lines(
            "From: Ana <ana@x>\nSubject: Re: RE: Saturn\nNewsgroups: tilde.astro,tilde.test\n" +
                "Followup-To: tilde.astro\nMessage-ID: <9@x>\nReferences: <1@x>\n\nRings!\n> old\n-- \nsig"
        ))
        assertEquals("Re: Saturn", Replies.subject(parent.subject))
        assertEquals(listOf("<1@x>", "<9@x>"), Replies.references(parent))
        assertEquals(listOf("tilde.astro"), Replies.newsgroups(parent, "tilde.test"))
        assertEquals("Ana wrote:\n> Rings!\n>> old\n\n", Replies.quote(parent))
    }

    @Test
    fun threadingWithMissingParentsAndLostReferences() {
        fun ov(n: Long, id: String, subject: String, date: Long, vararg refs: String) =
            Overview(n, subject, "u$n@x", date, id, refs.toList())

        val topics = Threader.build(listOf(
            // <a> is not on the server any more; two replies to it must stay together.
            ov(1, "<b>", "Re: Moon", 10, "<a>"),
            ov(2, "<c>", "Re: Moon", 20, "<a>"),
            ov(3, "<d>", "Re: Moon", 30, "<a>", "<b>"),
            // A separate topic, plus a reply whose client dropped References.
            ov(4, "<e>", "Mars", 40),
            ov(5, "<f>", "Re: Mars", 50),
        ))
        assertEquals(2, topics.size)
        val mars = topics[0]
        assertEquals("Mars", mars.subject)
        assertEquals(1, mars.replyCount)
        val moon = topics[1]
        assertEquals(listOf("<b>", "<d>", "<c>"), moon.messageIds)
        assertEquals(1, moon.tree[1].depth)
        assertEquals("<b>", moon.tree[1].parent?.messageId)
    }

    @Test
    fun postBuilderHeaders() {
        val raw = PostBuilder.build(
            Identity("José", "jose@tilde.test", signature = "~jose"),
            listOf("tilde.test"),
            "Café",
            "hola",
        )
        val head = raw.substringBefore("\n\n")
        assertTrue(head.contains("From: =?UTF-8?B?"))
        assertTrue(head.contains("Subject: =?UTF-8?B?"))
        assertTrue(raw.endsWith("hola\n\n-- \n~jose\n"))
        val parsed = ArticleParser.parse(lines(raw))
        assertEquals("Café", parsed.subject)
        assertEquals("José", parsed.author)
    }
}
