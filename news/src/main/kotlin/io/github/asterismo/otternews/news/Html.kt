/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.net.URI

/** El HTML de los mensajes y de los canales, pasado a texto como en el escritorio. */
object Html {
    private val ENTITY = Regex("""&(#\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,30});?""")

    /** Lo que se saca con su contenido. */
    private val HIDDEN = setOf("script", "style", "head", "title", "noscript", "template", "svg")
    private val BLOCKS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "table", "pre", "section", "article", "figure", "header",
        "footer", "dl", "address", "center", "aside", "nav", "main", "details", "summary",
    )

    private const val MAX_QUOTED = 2000
    private const val MAX_DEPTH = 8

    /**
     * Va de corrido, sin volver atrás, para que un mensaje hecho a propósito no pueda trabar el teléfono.
     * Con [base], los enlaces y las imágenes van numerados («texto[1]») y listados al final, con la dirección completa.
     */
    fun toText(html: String, base: String? = null, words: Words = Words.current): String {
        val out = Out()
        val links = LinkedHashMap<String, Int>()
        fun link(url: String): String = "[" + links.getOrPut(url) { links.size + 1 } + "]"
        var pos = 0
        var href: String? = null
        var linkStart = 0
        while (pos < html.length) {
            val lt = html.indexOf('<', pos).let { if (it < 0) html.length else it }
            if (lt > pos) out.text(entities(html.substring(pos, lt)))
            if (lt >= html.length) break
            if (html.startsWith("<!--", lt)) {
                val end = html.indexOf("-->", lt + 4)
                pos = if (end < 0) html.length else end + 3
                continue
            }
            if (html.startsWith("<![CDATA[", lt)) {
                val end = html.indexOf("]]>", lt + 9).let { if (it < 0) html.length else it }
                out.text(html.substring(lt + 9, end))
                pos = minOf(end + 3, html.length)
                continue
            }
            val next = html.getOrElse(lt + 1) { ' ' }
            if (!next.isLetter() && next !in "/!?") {
                out.text("<")
                pos = lt + 1
                continue
            }
            val end = tagEnd(html, lt)
            if (end < 0) { // Si no queda ningún «>», tampoco hay más etiquetas.
                out.text(entities(html.substring(lt)))
                break
            }
            pos = end + 1
            val closing = next == '/'
            val from = lt + if (closing) 2 else 1
            var to = from
            while (to < end && html[to].isLetterOrDigit()) to++
            val name = html.substring(from, to).lowercase()
            when {
                name in HIDDEN -> if (!closing && html[end - 1] != '/') {
                    val close = html.indexOf("</$name", pos, ignoreCase = true)
                    pos = if (close < 0) html.length else html.indexOf('>', close).let { if (it < 0) html.length else it + 1 }
                }
                name == "br" -> out.newLine()
                name == "blockquote" -> {
                    out.breaks(2)
                    out.depth = (out.depth + if (closing) -1 else 1).coerceIn(0, MAX_DEPTH)
                }
                name in BLOCKS -> {
                    out.breaks(2)
                    if (name == "pre") out.pre = (out.pre + if (closing) -1 else 1).coerceAtLeast(0)
                }
                name == "li" || name == "dt" || name == "dd" || name == "tr" -> {
                    out.breaks(1)
                    if (name == "li" && !closing) out.text("• ")
                }
                name == "td" || name == "th" -> if (!closing) out.space()
                name == "hr" -> {
                    out.breaks(2)
                    out.text("————")
                    out.breaks(2)
                }
                name == "img" && !closing -> {
                    val tag = html.substring(to, end)
                    val alt = attribute(tag, "alt").orEmpty()
                    val src = attribute(tag, "src").orEmpty()
                    out.space()
                    out.text(if (alt.isEmpty()) words.image else words.imageNamed.format(alt))
                    if (base != null && src.isNotEmpty() && !src.startsWith("data:")) out.append(link(absolute(base, src)))
                }
                name == "a" -> if (!closing) {
                    href = attribute(html.substring(to, end), "href")
                    linkStart = out.length
                } else {
                    val url = href?.takeIf { it.isNotEmpty() && it[0] != '#' && !it.startsWith("javascript:", ignoreCase = true) }
                    href = null
                    if (url != null && base != null) {
                        val full = absolute(base, url)
                        val label = out.since(linkStart).trim()
                        // Sin número si el texto ya es la dirección.
                        if (label.isNotEmpty() && label != full) out.append(link(full))
                    }
                }
            }
        }
        val text = tidy(out.toString())
        if (links.isEmpty()) return text
        return text + "\n\n" + words.links + links.entries.joinToString("") { (url, n) -> "\n[$n] $url" }
    }

    /** Sin espacios al final de los renglones ni más de uno en blanco seguido. */
    private fun tidy(s: String): String {
        val out = StringBuilder(s.length)
        var blank = false
        for (line in s.lineSequence()) {
            val l = line.trimEnd()
            val empty = l.isEmpty() || l == ">"
            if (empty && (blank || out.isEmpty())) continue
            blank = empty
            out.append(l).append('\n')
        }
        return out.toString().trimEnd('\n')
    }

    fun absolute(base: String, url: String): String {
        if ("://" in url || url.startsWith("mailto:", ignoreCase = true)) return url
        return runCatching {
            // Sin la barra final, Java pega la dirección relativa al nombre del servidor.
            val b = URI(base.trim()).let { if (it.rawPath.isNullOrEmpty()) it.resolve("/") else it }
            b.resolve(url.replace(" ", "%20")).toString()
        }.getOrDefault(url)
    }

    /** El valor de un atributo, de lo que hay en la etiqueta después del nombre. */
    fun attribute(tag: String, name: String): String? {
        var i = 0
        while (i < tag.length) {
            while (i < tag.length && (tag[i].isWhitespace() || tag[i] == '/')) i++
            val from = i
            while (i < tag.length && !tag[i].isWhitespace() && tag[i] != '=' && tag[i] != '/') i++
            val key = tag.substring(from, i)
            while (i < tag.length && tag[i].isWhitespace()) i++
            var value = ""
            if (i < tag.length && tag[i] == '=') {
                i++
                while (i < tag.length && tag[i].isWhitespace()) i++
                val quote = tag.getOrNull(i)
                if (quote == '"' || quote == '\'') {
                    val end = tag.indexOf(quote, i + 1).let { if (it < 0) tag.length else it }
                    value = tag.substring(i + 1, end)
                    i = end + 1
                } else {
                    val start = i
                    while (i < tag.length && !tag[i].isWhitespace()) i++
                    value = tag.substring(start, i)
                }
            } else if (i == from) {
                i++
            }
            if (key.equals(name, ignoreCase = true)) return entities(value).trim()
        }
        return null
    }

    /** El «>» que cierra la etiqueta, sin contar los que están entre comillas; -1 si no hay. */
    fun tagEnd(s: String, from: Int): Int {
        val first = s.indexOf('>', from)
        if (first < 0) return -1
        var quote = ' '
        var i = from
        while (i < s.length && i < first + MAX_QUOTED) {
            val c = s[i]
            when {
                quote != ' ' -> if (c == quote) quote = ' '
                c == '>' -> return i
                (c == '"' || c == '\'') && s[i - 1] == '=' -> quote = c
            }
            // Lo que hay hasta el primer «>» puede ser largo (una imagen data:), pero se recorre una sola vez.
            i++
        }
        return first
    }

    /** Junta espacios y renglones vacíos a medida que escribe, y pone los «> » de las citas. */
    private class Out {
        private val sb = StringBuilder()
        private var space = false
        private var lineStart = true
        var depth = 0
        var pre = 0
        val length: Int get() = sb.length

        fun since(i: Int): String = sb.substring(i.coerceAtMost(sb.length))

        fun space() {
            space = !lineStart
        }

        fun append(t: String) {
            sb.append(t)
        }

        fun text(t: String) {
            for (c in t) {
                val blank = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u00a0'
                if (pre == 0 && blank) {
                    if (!lineStart) space = true
                    continue
                }
                if (pre > 0 && c == '\r') continue
                if (pre > 0 && c == '\n') {
                    newLine()
                    continue
                }
                if (lineStart) {
                    repeat(depth) { sb.append("> ") }
                    lineStart = false
                } else if (space) {
                    sb.append(' ')
                }
                space = false
                sb.append(c)
            }
        }

        fun newLine() {
            sb.append('\n')
            lineStart = true
            space = false
        }

        /** Asegura al menos [n] saltos. */
        fun breaks(n: Int) {
            space = false
            lineStart = true
            if (sb.isEmpty()) return
            while (!sb.endsWith("\n".repeat(n))) sb.append('\n')
        }

        override fun toString() = sb.toString()
    }

    fun entities(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        val code = when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toInt(16)
            e.startsWith("#") -> e.drop(1).toInt()
            else -> NAMED[e] ?: 0
        }
        if (code == 0 || !Character.isValidCodePoint(code) || code in 0xD800..0xDFFF) m.value else String(Character.toChars(code))
    }

    private val NAMED: Map<String, Int> = buildMap {
        (
            "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot " +
                "cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml " +
                "Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig " +
                "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute " +
                "ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
            ).split(' ').forEachIndexed { i, n -> put(n, 160 + i) }
        putAll(
            mapOf(
                "amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39, "euro" to 0x20AC, "hellip" to 0x2026, "bull" to 0x2022,
                "ndash" to 0x2013, "mdash" to 0x2014, "lsquo" to 0x2018, "rsquo" to 0x2019, "sbquo" to 0x201A, "ldquo" to 0x201C,
                "rdquo" to 0x201D, "bdquo" to 0x201E, "lsaquo" to 0x2039, "rsaquo" to 0x203A, "trade" to 0x2122, "larr" to 0x2190,
                "uarr" to 0x2191, "rarr" to 0x2192, "darr" to 0x2193, "OElig" to 0x152, "oelig" to 0x153, "Scaron" to 0x160,
                "scaron" to 0x161, "Yuml" to 0x178, "minus" to 0x2212, "ne" to 0x2260, "le" to 0x2264, "ge" to 0x2265, "infin" to 0x221E,
                "ensp" to 0x2002, "emsp" to 0x2003, "thinsp" to 0x2009, "zwnj" to 0x200C, "zwj" to 0x200D, "check" to 0x2713,
                "hearts" to 0x2665, "dagger" to 0x2020, "permil" to 0x2030, "circ" to 0x2C6, "tilde" to 0x2DC,
            ),
        )
    }
}
