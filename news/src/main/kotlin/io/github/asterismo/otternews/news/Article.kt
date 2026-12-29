/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.ByteArrayOutputStream
import java.util.Base64

/** One overview (OVER/XOVER) line: the headers needed to list and thread articles. */
data class Overview(
    val number: Long,
    val subject: String,
    val from: String,
    val date: Long,
    val messageId: String,
    val references: List<String>,
    val bytes: Int = 0,
    val lines: Int = 0,
) {
    val author: String get() = Addresses.displayName(from)
}

object OverviewParser {
    private val msgId = Regex("""<[^<>\s]+>""")

    fun parseReferences(s: String?): List<String> =
        if (s.isNullOrBlank()) emptyList() else msgId.findAll(s).map { it.value }.toList()

    /** Parse one raw overview line (tab separated). Returns null if it is unusable. */
    fun parse(line: ByteArray): Overview? {
        val fields = splitTabs(line).map { Text.decodeBytes(it) }
        if (fields.size < 5) return null
        val number = fields[0].trim().toLongOrNull() ?: return null
        val date = fields.getOrElse(3) { "" }
        return Overview(
            number = number,
            subject = MimeWords.decode(fields[1]).trim(),
            from = MimeWords.decode(fields[2]).trim(),
            date = Dates.parse(date),
            messageId = fields[4].trim(),
            references = parseReferences(fields.getOrNull(5)),
            bytes = fields.getOrNull(6)?.trim()?.toIntOrNull() ?: 0,
            lines = fields.getOrNull(7)?.trim()?.toIntOrNull() ?: 0,
        )
    }

    private fun splitTabs(b: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>(10)
        var start = 0
        for (i in b.indices) {
            if (b[i] == '\t'.code.toByte()) {
                out += b.copyOfRange(start, i)
                start = i + 1
            }
        }
        out += b.copyOfRange(start, b.size)
        return out
    }
}

class Headers(val list: List<Pair<String, String>>) {
    operator fun get(name: String): String? =
        list.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    fun decoded(name: String): String? = get(name)?.let { MimeWords.decode(it).trim() }
}

data class ContentType(val type: String, val params: Map<String, String>) {
    val charset: String? get() = params["charset"]
    val isText: Boolean get() = type.startsWith("text/")
    val isMultipart: Boolean get() = type.startsWith("multipart/")

    companion object {
        val DEFAULT = ContentType("text/plain", emptyMap())

        fun parse(v: String?): ContentType {
            if (v.isNullOrBlank()) return DEFAULT
            val parts = splitParams(v)
            val type = parts.first().trim().lowercase().ifEmpty { "text/plain" }
            val params = parts.drop(1).mapNotNull { p ->
                val i = p.indexOf('=')
                if (i < 0) null else p.substring(0, i).trim().lowercase() to p.substring(i + 1).trim().trim('"')
            }.toMap()
            return ContentType(type, params)
        }

        private fun splitParams(v: String): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var quoted = false
            for (c in v) {
                when {
                    c == '"' -> { quoted = !quoted; cur.append(c) }
                    c == ';' && !quoted -> { out += cur.toString(); cur.setLength(0) }
                    else -> cur.append(c)
                }
            }
            out += cur.toString()
            return out
        }
    }
}

/** A fetched article, already decoded to displayable text. */
data class Article(val headers: Headers, val body: String) {
    val messageId: String get() = headers["Message-ID"]?.trim().orEmpty()
    val subject: String get() = headers.decoded("Subject").orEmpty()
    val from: String get() = headers.decoded("From").orEmpty()
    val author: String get() = Addresses.displayName(from)
    val dateRaw: String get() = headers["Date"]?.trim().orEmpty()
    val date: Long get() = Dates.parse(dateRaw)
    val newsgroups: List<String>
        get() = headers["Newsgroups"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val followupTo: List<String>
        get() = headers["Followup-To"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val references: List<String> get() = OverviewParser.parseReferences(headers["References"])
}

object ArticleParser {
    private const val MAX_DEPTH = 8
    private const val LF = '\n'.code.toByte()

    /** Un artículo entero, como llegó (sin los puntos duplicados), con «\n» o «\r\n». */
    fun parse(raw: ByteArray): Article {
        val (headers, start) = splitHeaders(raw, 0, raw.size)
        val d = Decoded()
        entity(headers, raw, start, raw.size, d, 0)
        val text = d.text?.trimEnd('\n', ' ').orEmpty()
        return Article(headers, listOf(text, d.notes.joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n\n"))
    }

    fun parse(lines: List<ByteArray>): Article = parse(join(lines))

    fun join(lines: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(lines.sumOf { it.size + 1 })
        for (l in lines) {
            out.write(l)
            out.write('\n'.code)
        }
        return out.toByteArray()
    }

    /** Solo los encabezados. */
    fun headers(raw: ByteArray): Headers = splitHeaders(raw, 0, raw.size).first

    /** Los encabezados y dónde empieza el cuerpo. */
    private fun splitHeaders(b: ByteArray, from: Int, to: Int): Pair<Headers, Int> {
        val out = ArrayList<Pair<String, String>>()
        var pos = from
        while (pos < to) {
            val nl = lineEnd(b, pos, to)
            val line = Text.decodeBytes(b.copyOfRange(pos, contentEnd(b, pos, nl)))
            pos = minOf(nl + 1, to)
            if (line.isEmpty()) break
            if ((line[0] == ' ' || line[0] == '\t') && out.isNotEmpty()) {
                val (k, v) = out.removeAt(out.size - 1)
                out += k to (v + line) // al desplegar queda el espacio del comienzo
                continue
            }
            val i = line.indexOf(':')
            if (i > 0) out += line.substring(0, i).trim() to line.substring(i + 1).trim()
        }
        return Headers(out) to pos
    }

    private fun lineEnd(b: ByteArray, from: Int, to: Int): Int {
        var i = from
        while (i < to && b[i] != LF) i++
        return i
    }

    private fun contentEnd(b: ByteArray, from: Int, nl: Int) = if (nl > from && b[nl - 1] == '\r'.code.toByte()) nl - 1 else nl

    /** El primer texto que se encuentra, y lo que no se muestra. */
    private class Decoded {
        var text: String? = null
        val notes = ArrayList<String>()
    }

    private fun entity(h: Headers, b: ByteArray, from: Int, to: Int, d: Decoded, depth: Int) {
        val ct = ContentType.parse(h["Content-Type"])
        val disposition = h["Content-Disposition"].orEmpty()
        if (ct.isMultipart && depth < MAX_DEPTH) return multipart(ct, b, from, to, d, depth)
        if (ct.type == "message/rfc822" && depth < MAX_DEPTH) {
            val (inner, start) = splitHeaders(b, from, to)
            return entity(inner, b, start, to, d, depth + 1)
        }
        val attached = depth > 0 && disposition.startsWith("attachment", ignoreCase = true)
        if (!ct.isText || d.text != null || attached) {
            d.notes += note(ct, disposition, to - from)
            return
        }
        val body = b.copyOfRange(from, to)
        val bytes = when (h["Content-Transfer-Encoding"]?.trim()?.lowercase()) {
            "quoted-printable" -> decodeQuotedPrintable(body)
            "base64" -> runCatching { Base64.getMimeDecoder().decode(body) }.getOrDefault(body)
            else -> body
        }
        val text = Text.decodeBytes(bytes, Text.charsetOrNull(ct.charset)).replace("\r\n", "\n").replace("\u0000", "")
        d.text = when {
            // Las entradas de los canales traen Content-Base: los enlaces van numerados al final.
            ct.type == "text/html" -> Html.toText(text, h["Content-Base"]?.trim()?.ifEmpty { null })
            ct.params["format"].equals("flowed", ignoreCase = true) ->
                Flowed.unflow(text, delsp = ct.params["delsp"].equals("yes", ignoreCase = true))
            else -> text
        }
    }

    private fun multipart(ct: ContentType, b: ByteArray, from: Int, to: Int, d: Decoded, depth: Int) {
        val boundary = ct.params["boundary"]
        if (boundary.isNullOrEmpty()) {
            if (d.text == null) d.text = Text.decodeBytes(b.copyOfRange(from, to))
            return
        }
        val open = "--$boundary".toByteArray(Charsets.UTF_8)
        val parts = ArrayList<IntRange>()
        var start = -1
        var pos = from
        while (pos < to) {
            val nl = lineEnd(b, pos, to)
            val end = contentEnd(b, pos, nl)
            if (end - pos >= open.size && open.indices.all { b[pos + it] == open[it] }) {
                // Después del separador solo puede haber «--» o espacios: si no, es otro que empieza igual.
                val rest = String(b, pos + open.size, end - pos - open.size, Charsets.ISO_8859_1).trimEnd()
                if (rest.isEmpty() || rest == "--") {
                    // La parte termina antes del salto que precede al separador.
                    if (start >= 0) parts += start until maxOf(start, contentEnd(b, start, pos - 1))
                    start = if (rest.isEmpty()) minOf(nl + 1, to) else -1
                    if (rest == "--") break
                }
            }
            pos = nl + 1
        }
        if (start >= 0) parts += start until to

        val heads = parts.map { splitHeaders(b, it.first, it.last + 1) }
        fun show(i: Int) = entity(heads[i].first, b, heads[i].second, parts[i].last + 1, d, depth + 1)
        if (ct.type == "multipart/alternative") {
            // El texto simple; si no hay, la primera que se pueda leer.
            val plain = heads.indexOfFirst { ContentType.parse(it.first["Content-Type"]).type == "text/plain" }
            if (plain >= 0) return show(plain)
            for (i in parts.indices) {
                show(i)
                if (d.text != null) return
            }
        } else {
            for (i in parts.indices) show(i)
        }
    }

    private fun note(ct: ContentType, disposition: String, size: Int): String {
        val w = Words.current
        val name = ct.params["name"] ?: ContentType.parse(disposition.ifEmpty { "x" }).params["filename"]
        // Aproximado: casi siempre va en base64.
        val kb = size * 3L / 4 / 1000
        val shown = if (kb < 1) "${size * 3L / 4} B" else if (kb < 1000) "$kb kB" else "${kb / 1000} MB"
        return w.attachment.format(name?.let { MimeWords.decode(it) } ?: w.unnamed, ct.type, shown)
    }

    fun decodeQuotedPrintable(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt() and 0xFF
            if (c == '='.code) {
                // soft line break
                if (i + 1 < b.size && b[i + 1] == '\n'.code.toByte()) { i += 2; continue }
                if (i + 2 < b.size && b[i + 1] == '\r'.code.toByte() && b[i + 2] == '\n'.code.toByte()) { i += 3; continue }
                if (i + 2 < b.size) {
                    val hex = String(byteArrayOf(b[i + 1], b[i + 2]), Charsets.US_ASCII).toIntOrNull(16)
                    if (hex != null) { out.write(hex); i += 3; continue }
                }
            }
            out.write(c)
            i++
        }
        return out.toByteArray()
    }
}

/** RFC 3676 format=flowed. */
object Flowed {
    fun unflow(text: String, delsp: Boolean): String {
        val out = StringBuilder(text.length)
        var para: StringBuilder? = null
        var paraDepth = 0

        fun emit() {
            val p = para ?: return
            if (paraDepth > 0) out.append(">".repeat(paraDepth)).append(' ')
            out.append(p).append('\n')
            para = null
        }

        for (raw in text.split('\n')) {
            var line = raw
            var depth = 0
            while (line.startsWith(">")) { depth++; line = line.substring(1) }
            if (line.startsWith(" ")) line = line.substring(1) // space-stuffing / quote separator
            val isSig = line == "-- "
            val flowed = !isSig && line.endsWith(" ")
            if (para != null && depth != paraDepth) emit()
            if (para == null) { para = StringBuilder(); paraDepth = depth }
            para!!.append(if (flowed && delsp) line.dropLast(1) else line)
            if (!flowed) emit()
        }
        emit()
        return out.toString().trimEnd('\n')
    }
}

/** Cuántos «>» tiene el comienzo del renglón, con o sin espacios en el medio. */
fun quoteLevel(line: String): Int {
    var n = 0
    for (c in line) if (c == '>') n++ else if (c != ' ') break
    return if (line.startsWith(">")) n else 0
}

/** Splits a body into plain text, quoted blocks and the signature, for display. */
object BodySegments {
    enum class Kind { TEXT, QUOTE, SIGNATURE }
    data class Segment(val kind: Kind, val lines: List<String>) {
        val text: String get() = lines.joinToString("\n")
    }

    fun split(body: String): List<Segment> {
        val lines = body.split('\n')
        val sigAt = lines.indexOfLast { it == "-- " }
        val main = if (sigAt >= 0) lines.subList(0, sigAt) else lines
        val out = ArrayList<Segment>()
        var kind: Kind? = null
        var cur = ArrayList<String>()
        for (l in main) {
            val k = if (l.startsWith(">")) Kind.QUOTE else Kind.TEXT
            if (k != kind && cur.isNotEmpty()) { out += Segment(kind!!, cur); cur = ArrayList() }
            kind = k
            cur += l
        }
        if (cur.isNotEmpty()) out += Segment(kind!!, cur)
        if (sigAt >= 0 && sigAt + 1 < lines.size) out += Segment(Kind.SIGNATURE, lines.subList(sigAt + 1, lines.size))
        // Drop segments that are only blank lines, and trim blank edges of text segments.
        return out.mapNotNull { s ->
            val trimmed = s.lines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
            if (trimmed.isEmpty()) null else s.copy(lines = trimmed)
        }
    }
}

/** Helpers to start a reply. */
object Replies {
    private val rePrefix = Regex("""^(\s*(re|aw|sv|fwd?)(\[\d+])?\s*:\s*)+""", RegexOption.IGNORE_CASE)

    fun stripRe(s: String): String = rePrefix.replace(s, "").trim()

    fun isReply(s: String): Boolean = rePrefix.containsMatchIn(s)

    fun subject(original: String): String = "Re: " + stripRe(original)

    /** References for a follow-up: the parent's references plus the parent itself (RFC 5537 §3.4.4). */
    fun references(parent: Article): List<String> {
        val refs = parent.references.toMutableList()
        if (parent.messageId.isNotEmpty()) refs += parent.messageId
        return refs
    }

    /** Where a follow-up goes: Followup-To if present (and not "poster"), else Newsgroups. */
    fun newsgroups(parent: Article, fallback: String): List<String> {
        val f = parent.followupTo.filter { !it.equals("poster", ignoreCase = true) }
        return f.ifEmpty { parent.newsgroups.ifEmpty { listOf(fallback) } }
    }

    fun quote(parent: Article): String {
        val lines = parent.body.split('\n')
        val sigAt = lines.indexOfLast { it == "-- " }
        val content = (if (sigAt >= 0) lines.subList(0, sigAt) else lines)
            .dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        val note = Words.current.attachment.substringBefore("%")
        val quoted = content.filterNot { note.isNotEmpty() && it.startsWith(note) }.joinToString("\n") { l ->
            when {
                l.startsWith(">") -> ">$l"
                l.isEmpty() -> ">"
                else -> "> $l"
            }
        }
        val w = Words.current
        return w.wrote.format(parent.author.ifEmpty { w.someone }) + "\n$quoted\n\n"
    }
}

data class Identity(
    val name: String,
    val email: String,
    val signature: String = "",
    val organization: String = "",
)

object PostBuilder {
    const val USER_AGENT = "OtterNews/0.1 (Android)"

    /** Build the raw article (headers + body). Without [messageId] the server chooses one. */
    fun build(
        id: Identity,
        newsgroups: List<String>,
        subject: String,
        body: String,
        references: List<String> = emptyList(),
        date: java.util.Date = java.util.Date(),
        followupTo: List<String> = emptyList(),
        messageId: String? = null,
    ): String {
        require(id.email.isNotBlank()) { "An e-mail address is required in From" }
        require(newsgroups.isNotEmpty()) { "At least one newsgroup is required" }
        val h = StringBuilder()
        fun header(k: String, v: String) { h.append(k).append(": ").append(v).append('\n') }

        header("From", Addresses.format(id.name, id.email))
        header("Newsgroups", newsgroups.joinToString(","))
        header("Subject", MimeWords.encode(subject.trim().ifEmpty { Words.current.noSubject }))
        header("Date", Dates.format(date))
        if (references.isNotEmpty()) header("References", trimReferences(references).joinToString("\n "))
        if (followupTo.isNotEmpty()) header("Followup-To", followupTo.joinToString(","))
        if (messageId != null) header("Message-ID", messageId)
        if (id.organization.isNotBlank()) header("Organization", MimeWords.encode(id.organization.trim()))
        header("User-Agent", USER_AGENT)
        header("MIME-Version", "1.0")
        header("Content-Type", "text/plain; charset=UTF-8")
        header("Content-Transfer-Encoding", "8bit")

        val text = buildString {
            append(body.replace("\r\n", "\n").trimEnd())
            if (id.signature.isNotBlank()) {
                append("\n\n-- \n")
                append(id.signature.replace("\r\n", "\n").trimEnd())
            }
        }
        return h.toString() + "\n" + text + "\n"
    }

    /** Keep References short: the first one plus the most recent ones. */
    fun trimReferences(refs: List<String>, max: Int = 20): List<String> =
        if (refs.size <= max) refs else listOf(refs.first()) + refs.takeLast(max - 1)
}
