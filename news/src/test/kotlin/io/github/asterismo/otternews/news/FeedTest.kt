/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream

class FeedTest {
    private val rss = """<?xml version="1.0"?>
        <!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]>
        <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:c="http://purl.org/rss/1.0/modules/content/" xmlns:a="http://www.w3.org/2005/Atom">
        <channel><title>Cielo &amp; m&aacute;s</title><a:link href="https://b.test/self"/><link>/blog</link>
        <item><dc:title>No</dc:title><title>Una &lt;b&gt;nota&lt;/b&gt;</title><link>/1</link><guid isPermaLink="false">id-1</guid>
          <pubDate>Mon, 7 Dec 2026 13:00:00 GMT</pubDate><author>ana@x.org (Ana)</author><description>corto</description>
          <c:encoded><![CDATA[<p>Hola <a href="/x">acá</a></p>]]></c:encoded></item>
        <item><guid>https://b.test/2</guid><description>Sin título, 1 < 2 & listo &x;</description></item>
        </channel></rss>"""

    @Test
    fun rss2() {
        val f = FeedParser.parse(rss, "https://b.test/rss")!!
        assertEquals("Cielo & más", f.title)
        assertEquals("https://b.test/blog", f.link)
        val (a, b) = f.items
        assertEquals(FeedItem("id-1", "Una nota", "https://b.test/1", "Ana", "<p>Hola <a href=\"/x\">acá</a></p>", true, 1796648400000), a)
        assertEquals("https://b.test/2", b.link)
        assertEquals("Sin título, 1 < 2 & listo &x;", b.content)
        assertEquals("Sin título, 1 < 2 & listo &x;", b.title)
    }

    @Test
    fun atomYRdf() {
        val f = FeedParser.parse(
            """<feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://a.test/"><title type="html">&lt;b&gt;Atom&lt;/b&gt;</title>
            <link rel="self" href="/feed.xml"/><link href="https://a.test/"/>
            <entry xml:base="notas/"><id>urn:1</id><title>Uno</title><link href="uno.html"/><updated>2026-12-07T23:04:00-03:00</updated>
            <author><name>Eva</name></author><content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">Hola <b>vos</b></div></content></entry></feed>""",
            "https://otro.test/feed.xml",
        )!!
        assertEquals("Atom", f.title)
        val e = f.items.single()
        assertEquals("https://a.test/notas/uno.html", e.link)
        assertEquals("Eva", e.author)
        assertEquals("Hola vos", Html.toText(e.content))
        assertEquals(1796695440000, e.date)

        val rdf = FeedParser.parse(
            """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <channel rdf:about="x"><title>Viejo</title></channel><item rdf:about="https://r.test/1"><title>Uno</title><dc:date>2026-12-08</dc:date></item></rdf:RDF>""", null,
        )!!
        assertEquals("https://r.test/1", rdf.items.single().guid)
        assertEquals(1796688000000, rdf.items.single().date)
        assertNull(FeedParser.parse("<html><body>hola</body></html>", null))
        assertNull(FeedParser.parse("nada", null))
    }

    @Test
    fun entradasComoArticulos() {
        val f = FeedParser.parse(rss, "https://b.test/rss")!!
        val all = FeedEntries.fresh("canal-1", f, emptySet(), 0)
        assertEquals(listOf(1L, 2L), all.map { it.overview.number })
        assertEquals("Una nota", all[0].overview.subject)
        val a = ArticleParser.parse(all[0].raw)
        assertEquals("Ana", a.author)
        assertEquals(1796648400000, a.date)
        assertEquals("https://b.test/1", a.headers["X-Link"])
        assertEquals("Hola acá[1]\n\nLinks:\n[1] https://b.test/x", a.body)
        // El mismo identificador que calcula el escritorio.
        assertEquals("<" + FeedParser.sha1("canal-1|id-1") + "@canal.otternews>", a.messageId)
        assertEquals("Cielo & más", all[1].overview.author)
        assertEquals(listOf(8L), FeedEntries.fresh("canal-1", f, setOf("id-1"), 7).map { it.overview.number })
    }

    @Test
    fun opml() {
        val l = Opml.parse(
            "<opml><body><outline text=\"Carpeta\"><outline text=\"A &amp; B\" xmlUrl=\"https://a.test/rss?a=1&amp;b=2\" htmlUrl=\"https://a.test\"/></outline></body></opml>",
        )!!
        assertEquals(listOf(Opml.Entry("A & B", "https://a.test/rss?a=1&b=2", "https://a.test")), l)
        assertEquals(l, Opml.parse(Opml.write("Mis \"canales\"", l)))
        assertNull(Opml.parse(rss))
    }

    @Test
    fun codificaciones() {
        val s = "<?xml version='1.0' encoding='ISO-8859-1'?><a>ñ</a>"
        assertEquals("ñ", Xml.parse(Xml.decode(s.toByteArray(Charsets.ISO_8859_1), "utf-8"))!!.text)
        assertEquals("ñ", Xml.parse(Xml.decode("<a>ñ</a>".toByteArray(Charsets.ISO_8859_1), "latin1"))!!.text)
        assertEquals("ñ", Xml.parse(Xml.decode("\uFEFF<a>ñ</a>".toByteArray(Charsets.UTF_16BE)))!!.text)
    }

    @Test
    fun unXmlHechoAPropositoNoTraba() {
        for (s in listOf("<a>".repeat(200_000), "<a b=\"".repeat(100_000), "</x>".repeat(200_000), "<rss><channel>" + "<item><title>x".repeat(20_000))) {
            val t = System.nanoTime()
            FeedParser.parse(s, null)
            Opml.parse(s)
            assertTrue((System.nanoTime() - t) / 1_000_000 < 3000)
        }
    }

    @Test
    fun http() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val at = "http://127.0.0.1:${s.address.port}"
        fun page(path: String, type: String, body: ByteArray, vararg headers: Pair<String, String>) = s.createContext(path) { x ->
            x.responseHeaders.add("Content-Type", type)
            for ((k, v) in headers) x.responseHeaders.add(k, v)
            if (x.requestHeaders.getFirst("If-None-Match") == "\"v1\"") x.sendResponseHeaders(304, -1) else {
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.write(body)
            }
            x.close()
        }
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(rss.toByteArray()) } }.toByteArray()
        page("/feed.xml", "application/rss+xml", gz, "Content-Encoding" to "gzip", "ETag" to "\"v1\"")
        page("/blog/", "text/html", "<html><head><LINK rel=alternate type='application/rss+xml' href='../viejo'></head></html>".toByteArray())
        page("/nada", "text/html", "<p>hola".toByteArray())
        s.createContext("/viejo") { x ->
            x.responseHeaders.add("Location", "/feed.xml")
            x.sendResponseHeaders(301, -1)
            x.close()
        }
        s.start()
        try {
            val http = Http()
            val p = http.probe("$at/blog/")
            assertEquals("$at/feed.xml", p.url)
            assertEquals("Cielo & más", p.feed.title)
            assertTrue(!p.encrypted)
            assertEquals(p.url, http.probe("127.0.0.1:${s.address.port}/viejo").url)
            val r = http.get(p.url)
            assertEquals("\"v1\"", r.etag)
            assertNull(http.get(p.url, etag = r.etag).body)
            assertThrows(NotAFeedException::class.java) { http.probe("$at/nada") }
            assertEquals(404, assertThrows(HttpException::class.java) { http.probe("$at/no") }.status)
        } finally {
            s.stop(0)
        }
        assertThrows(BadAddressException::class.java) { Http.normalize("file:///etc/passwd") }
        assertThrows(BadAddressException::class.java) { Http.normalize("https://usuario@banco.test/") }
        assertEquals("https://xn--and-6ma2c.test/ma%20%C3%B1a", Http.normalize("HTTPS://ñandú.test/ma ña#x").toString().let { it.replace(Regex("xn--[^.]+"), "xn--and-6ma2c") })
    }
}
