/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTest {
    @Test
    fun `newsrc ida y vuelta`() {
        val text = "comp.lang.c: 1-1520,1523\ntilde.projects! 1-40\n"
        val n = Newsrc("# comentario\n$text" + "nunca.visto! \nrota\n: 3\n")
        assertEquals(text, n.toString())
        assertEquals(listOf("comp.lang.c"), n.subscribed)
        assertTrue(n.isRead("comp.lang.c", 1520))
        assertFalse(n.isRead("comp.lang.c", 1521))
        assertEquals(listOf(1521L, 1522L, 1524L), n.unread("comp.lang.c", 1519L..1524L))
    }

    @Test
    fun `newsrc junta y parte tramos`() {
        val n = Newsrc("a: 5-10,20-30\n")
        n.mark("a", 11, 19)
        assertEquals("a: 5-30\n", n.toString())
        n.mark("a", 7, 8, read = false)
        n.mark("a", 1, 2)
        n.mark("a", 40)
        n.mark("a", 30, read = false)
        assertEquals("a: 1-2,5-6,9-29,40\n", n.toString())
        n.mark("a", 1, Long.MAX_VALUE - 1)
        n.mark("a", 50)
        assertEquals("a: 1-${Long.MAX_VALUE - 1}\n", n.toString())
        n.mark("a", 1, Long.MAX_VALUE - 1, read = false)
        assertEquals("a: \n", n.toString())
    }

    @Test
    fun `newsrc une dos equipos`() {
        val n = Newsrc("a: 1-5\nb! 1-3\n")
        n.merge("a! 4-9\nb: 7\nc: 1\n")
        assertEquals("a: 1-9\nb: 1-3,7\nc: 1\n", n.toString())
        n.setSubscribed("a", false)
        n.setSubscribed("a", true)
        assertEquals(listOf("b", "c", "a"), n.subscribed)
        // Un nombre raro no puede agregar renglones.
        n.setSubscribed("x", false)
        n.mark("x\ny", 1)
        assertEquals(3, n.toString().trim().lines().size)
    }

    @Test
    fun `buscar sin tildes ni mayusculas`() {
        assertEquals("accion", Fold.fold("Acción"))
        val t = "La CÁMARA, la ca\u0301mara y la camara. 🦦 cámara"
        val hits = Fold.find(t, "cámara")
        assertEquals(listOf("CÁMARA", "ca\u0301mara", "camara", "cámara"), hits.map { t.substring(it) })
        assertEquals(listOf(0..1, 2..3), Fold.find("aaaaa", "aa"))
        assertEquals(emptyList<IntRange>(), Fold.find("algo", "  "))
        assertEquals(listOf("ß"), Fold.find("Straße", "ss").map { "Straße".substring(it) })
    }

    @Test
    fun `html a texto`() {
        val html = """<html><head><title>no</title></head><body><script>if (a < b) nada</script>
            <h1>T&iacute;tulo</h1><p>Uno <b>dos</b><br>tres</p><ul><li>a<li>b</ul>
            <blockquote><p>cita</p><p>más</p></blockquote><pre>x  y
z</pre> 3 < 4 &amp; 5<!-- nada --></body>"""
        assertEquals("Título\n\nUno dos\ntres\n\n• a\n• b\n\n> cita\n\n> más\n\nx  y\nz\n\n3 < 4 & 5", Html.toText(html))
    }

    @Test
    fun `enlaces numerados`() {
        val html = """<p>Ver <a href="/nota?a=1&amp;b=2">la nota</a>, <a href='https://b.org/'>https://b.org/</a>,
            <a href="#abajo">abajo</a> y <a href="/nota?a=1&amp;b=2">otra vez</a>.</p><img alt="un mapa" src="m.png">"""
        assertEquals(
            "Ver la nota[1], https://b.org/, abajo y otra vez[1].\n\n[image: un mapa][2]\n\nLinks:\n" +
                "[1] https://a.org/nota?a=1&b=2\n[2] https://a.org/m.png",
            Html.toText(html, "https://a.org"),
        )
    }

    @Test(timeout = 5000)
    fun `html hecho para trabar`() {
        val n = 200_000
        for (s in listOf("<", "<a ", "<!--", "<a href='", "<blockquote>", "<b>", "&", "<script>", "<br>")) Html.toText(s.repeat(n / s.length), "https://a.org")
        assertTrue(Html.toText("<blockquote>".repeat(1000) + "x").length < 40)
    }

    private fun parse(s: String) = ArticleParser.parse(s.trimIndent().toByteArray())

    @Test
    fun `solo HTML y adjuntos`() {
        assertEquals("Hola", parse("Subject: x\nContent-Type: text/html\n\n<p>Hola</p>").body)
        val a = parse(
            """
            Subject: x
            Content-Type: multipart/mixed; boundary=B

            --B
            Content-Type: multipart/alternative; boundary=BC

            --BC
            Content-Type: text/html

            <b>no</b>
            --BC
            Content-Type: text/plain

            --Bueno, sí
            --BC--
            --B
            Content-Type: image/png; name="dibujo.png"
            Content-Transfer-Encoding: base64

            AAAA
            --B
            Content-Disposition: attachment; filename=notas.txt

            secreto
            --B--
            """,
        )
        assertEquals("--Bueno, sí\n\n[Attachment not shown: dibujo.png (image/png, 3 B)]\n[Attachment not shown: notas.txt (text/plain, 5 B)]", a.body)
    }

    @Test
    fun `mensajes raros no rompen`() {
        assertEquals("", ArticleParser.parse(ByteArray(0)).body)
        assertEquals("", parse("Content-Type: multipart/mixed; boundary=x\n\nnada").body)
        val nested = (0..50).joinToString("\n") { "Content-Type: multipart/mixed; boundary=b$it\n\n--b$it" }
        parse(nested)
        parse("Content-Type: message/rfc822\n\n".repeat(500))
    }

    @Test
    fun `niveles de cita`() {
        assertEquals(listOf(0, 1, 2, 3, 0), listOf("a > b", "> a", ">> a", "> > >a", " > a").map { quoteLevel(it) })
    }

    @Test
    fun `pedazos de un mensaje`() {
        val b = Blocks.of("Ana wrote:\n> uno\n> > dos\n>> tres\n> cuatro\n\nMío\n-- \nfirma")
        assertEquals(listOf(0, 1, 2, 1, 0, 0), b.map { it.level })
        assertEquals(listOf("Ana wrote:", "uno", "dos\ntres", "cuatro", "Mío", "firma"), b.map { it.text })
        assertEquals(1, b.filter { it.level > 0 }.map { it.group }.toSet().size)
    }

    @Test
    fun `direcciones en el texto`() {
        val t = "Mirá https://a.org/x_(y). O (http://b.org/), news:tilde.meta, <news:1@a.b> y nntp://c.org/g/3! mailto: nada https://"
        assertEquals(
            listOf("https://a.org/x_(y)", "http://b.org/", "news:tilde.meta", "news:1@a.b", "nntp://c.org/g/3"),
            Links.find(t).map { it.url },
        )
        assertTrue(Links.find(t).all { t.substring(it.range) == it.url })
    }
}
