/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Date

/** Una entrada de un canal. [date] en milisegundos, 0 si no trae. */
data class FeedItem(
    /** Lo que la identifica siempre, en un renglón. */
    val guid: String,
    val title: String,
    val link: String?,
    val author: String?,
    val content: String,
    val html: Boolean,
    val date: Long,
)

data class Feed(val title: String, val link: String?, val items: List<FeedItem>)

/** Canales RSS 2.0, RSS 1.0 (RDF) y Atom, leídos como en el escritorio. */
object FeedParser {
    private const val ATOM = "http://www.w3.org/2005/Atom"
    private const val CONTENT = "http://purl.org/rss/1.0/modules/content/"
    private const val DC = "http://purl.org/dc/elements/1.1/"
    private const val MAX_TITLE = 80

    /** null si no es un canal: puede ser una página. */
    fun parse(text: String, url: String?): Feed? {
        val root = Xml.parse(text) ?: return null
        val title: String?
        val link: String?
        val items: List<FeedItem>
        when (root.name) {
            "feed" -> {
                val base = root.base(url)
                title = oneLine(root.child("title", ATOM)?.let { atomText(it).first })
                link = atomLink(root, base)
                items = root.children.filter { it.name == "entry" && it.namespace == ATOM }.map { atomEntry(it, url) }
            }
            "rss", "RDF" -> {
                val chan = root.plain("channel")
                title = oneLine(chan?.plain("title")?.text)
                link = chan?.plain("link")?.text?.let { complete(url, it) }
                // RSS 2.0: las entradas van adentro del canal; RSS 1.0: al lado.
                items = (chan?.children.orEmpty() + root.children).filter { it.name == "item" }.map { rssItem(it, url) }
            }
            else -> return null
        }
        return Feed(title ?: link ?: url ?: Words.current.unnamed, link, items)
    }

    /** El canal que anuncia una página con <link rel="alternate">. */
    fun discover(html: String, url: String): String? {
        var i = html.indexOf("<link", ignoreCase = true)
        while (i >= 0) {
            val end = Html.tagEnd(html, i)
            if (end < 0) return null
            val tag = html.substring(i + 5, end)
            val rel = Html.attribute(tag, "rel").orEmpty().lowercase()
            val type = Html.attribute(tag, "type").orEmpty().lowercase()
            val href = Html.attribute(tag, "href").orEmpty()
            if (href.isNotEmpty() && "alternate" in rel && listOf("rss", "atom", "rdf").any { it in type }) return Html.absolute(url, href)
            i = html.indexOf("<link", end, ignoreCase = true)
        }
        return null
    }

    /** Sin espacio de nombres propio: que dc:title no pase por title. */
    private fun Xml.plain(name: String): Xml? = children.firstOrNull { it.name == name && it.namespace != DC && it.namespace != CONTENT && it.namespace != ATOM }

    private fun complete(base: String?, link: String): String = if (base == null) link else Html.absolute(base, link)

    private fun rssItem(n: Xml, base: String?): FeedItem {
        val id = n.plain("guid")
        val guid = id?.text
        val link = n.plain("link")?.text
            ?: guid?.takeIf { "://" in it && !id.attribute("isPermaLink").equals("false", ignoreCase = true) }
        val content = n.child("encoded", CONTENT)?.text ?: n.plain("description")?.text ?: ""
        return finish(
            guid ?: n.attribute("rdf:about"), oneLine(n.plain("title")?.text) ?: oneLine(n.child("title", DC)?.text), link,
            n.child("creator", DC)?.text ?: n.plain("author")?.text?.let { Addresses.displayName(it) },
            content, looksHtml(content), date(n.plain("pubDate")?.text ?: n.child("date", DC)?.text), base,
        )
    }

    private fun atomEntry(n: Xml, url: String?): FeedItem {
        val base = n.base(url)
        val (content, html) = (n.child("content", ATOM)?.takeIf { it.text != null } ?: n.child("summary", ATOM))?.let { atomText(it) } ?: ("" to false)
        return finish(
            n.child("id", ATOM)?.text, oneLine(n.child("title", ATOM)?.let { atomText(it).first }), atomLink(n, base),
            n.child("author", ATOM)?.child("name", ATOM)?.text, content, html || looksHtml(content),
            date(n.child("published", ATOM)?.text ?: n.child("updated", ATOM)?.text), base,
        )
    }

    private fun atomLink(n: Xml, base: String?): String? = n.children
        .firstOrNull { it.name == "link" && it.namespace == ATOM && (it.attribute("rel") ?: "alternate") == "alternate" }
        ?.attribute("href")?.let { complete(base, it) }

    private fun atomText(n: Xml): Pair<String, Boolean> {
        val type = n.attribute("type").orEmpty().lowercase()
        return if (type == "xhtml") n.inner.trim() to true else n.text.orEmpty() to ("html" in type)
    }

    private fun finish(id: String?, title: String?, link: String?, author: String?, content: String, html: Boolean, date: Long, base: String?): FeedItem {
        val full = link?.let { complete(base, it) }
        val guid = id?.ifEmpty { null } ?: full ?: sha1("${title.orEmpty()}|$content")
        return FeedItem(line(guid), title ?: start(content, html), full, author?.let { line(it) }?.ifEmpty { null }, content, html, date)
    }

    /** Las entradas sin título muestran el principio del texto. */
    private fun start(content: String, html: Boolean): String {
        val t = (if (html) Html.toText(content) else content).trim().substringBefore('\n').trim()
        if (t.isEmpty()) return Words.current.noSubject
        return if (t.codePointCount(0, t.length) > MAX_TITLE) t.substring(0, t.offsetByCodePoints(0, MAX_TITLE - 3)) + "…" else t
    }

    /** Un título en un renglón, sin etiquetas. */
    private fun oneLine(s: String?): String? =
        s?.let { line(if ('<' in it || '&' in it) Html.toText(it) else it) }?.ifEmpty { null }

    private val HTML = Regex("""<[A-Za-z/!]""")

    private fun looksHtml(s: String): Boolean = HTML.containsMatchIn(s) || ('&' in s && ';' in s)

    fun date(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val t = s.trim()
        val usual = Dates.parse(t)
        if (usual > 0) return usual
        val iso = t.replace(' ', 'T')
        return listOf(
            { OffsetDateTime.parse(iso).toInstant() },
            { LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC) },
            { LocalDate.parse(iso).atStartOfDay().toInstant(ZoneOffset.UTC) },
        ).firstNotNullOfOrNull { f -> runCatching { f().toEpochMilli() }.getOrNull() } ?: 0
    }

    private val BLANK = Regex("""\s+""")
    fun line(s: String): String = s.replace(BLANK, " ").trim()

    fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Una entrada guardada como si fuera un artículo de Usenet, igual que en el escritorio. */
class FeedEntry(val guid: String, val overview: Overview, val raw: ByteArray)

object FeedEntries {
    /** Las que se guardan por canal. */
    const val MAX = 500

    /** Una entrada más larga que esto se corta: es un libro, o un error. */
    private const val MAX_CONTENT = 300_000

    fun messageId(feedId: String, guid: String): String = "<${FeedParser.sha1("$feedId|$guid")}@canal.otternews>"

    /** Las que no están en [seen], de la más vieja a la más nueva, numeradas desde [last] + 1. */
    fun fresh(feedId: String, feed: Feed, seen: Set<String>, last: Long, now: Long = System.currentTimeMillis()): List<FeedEntry> {
        val known = HashSet(seen)
        return feed.items.withIndex().reversed().filter { known.add(it.value.guid) }
            // Las que no traen fecha quedan en el orden del canal, que suele ir de la más nueva a la más vieja.
            .map { (i, it) -> if (it.date > 0) it else it.copy(date = now - (i + 1) * 1000L) }
            .sortedBy { it.date }
            .mapIndexed { i, it -> entry(feedId, feed.title, it, last + 1 + i) }
    }

    private fun entry(feedId: String, feedTitle: String, it: FeedItem, number: Long): FeedEntry {
        val id = messageId(feedId, it.guid)
        val from = it.author ?: FeedParser.line(feedTitle)
        val raw = buildString {
            append("Message-ID: $id\nFrom: $from\nSubject: ${it.title}\nDate: ${Dates.format(Date(it.date))}\nNewsgroups: $feedId\n")
            it.link?.let { l -> FeedParser.line(l) }?.let { l -> append("Content-Base: $l\nX-Link: $l\n") }
            append("Content-Type: text/${if (it.html) "html" else "plain"}; charset=UTF-8\n\n${it.content.take(MAX_CONTENT)}\n")
        }
        val bytes = raw.toByteArray()
        return FeedEntry(it.guid, Overview(number, it.title, from, it.date, id, emptyList(), bytes.size, raw.count { c -> c == '\n' }), bytes)
    }
}

/** Una lista de canales en OPML. */
object Opml {
    data class Entry(val title: String, val url: String, val site: String?)

    /** null si no es OPML. */
    fun parse(text: String): List<Entry>? {
        val root = Xml.parse(text)?.takeIf { it.name.equals("opml", ignoreCase = true) } ?: return null
        val out = ArrayList<Entry>()
        fun walk(n: Xml) {
            for (c in n.children) {
                val url = c.attribute("xmlUrl").orEmpty()
                if (c.name == "outline" && url.isNotEmpty()) {
                    out += Entry(c.attribute("title")?.ifEmpty { null } ?: c.attribute("text")?.ifEmpty { null } ?: url, url, c.attribute("htmlUrl")?.ifEmpty { null })
                }
                walk(c) // las carpetas
            }
        }
        root.child("body")?.let { walk(it) }
        return out
    }

    fun write(title: String, entries: List<Entry>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n  <head>\n    <title>${Xml.escape(title)}</title>\n  </head>\n  <body>\n")
        for (e in entries) {
            val t = Xml.escape(e.title)
            append("    <outline type=\"rss\" text=\"$t\" title=\"$t\" xmlUrl=\"${Xml.escape(e.url)}\"")
            if (!e.site.isNullOrEmpty()) append(" htmlUrl=\"${Xml.escape(e.site)}\"")
            append("/>\n")
        }
        append("  </body>\n</opml>\n")
    }
}
