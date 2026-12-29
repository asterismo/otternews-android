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

    /** Parse the lines of an ARTICLE reply (dot-unstuffed, without CRLF). */
    fun parse(lines: List<ByteArray>): Article {
        val split = lines.indexOfFirst { it.isEmpty() }
        val headerLines = if (split < 0) lines else lines.subList(0, split)
        val bodyLines = if (split < 0) emptyList() else lines.subList(split + 1, lines.size)
        val headers = parseHeaders(headerLines)
        return Article(headers, decodeEntity(headers, joinLines(bodyLines)))
    }

    fun parseHeaders(lines: List<ByteArray>): Headers {
        val out = ArrayList<Pair<String, String>>()
        for (raw in lines) {
            val line = Text.decodeBytes(raw)
            if ((line.startsWith(" ") || line.startsWith("\t")) && out.isNotEmpty()) {
                val (k, v) = out.removeAt(out.size - 1)
                out += k to (v + line) // unfolding keeps the leading whitespace
                continue
            }
            val i = line.indexOf(':')
            if (i <= 0) continue
            out += line.substring(0, i).trim() to line.substring(i + 1).trim()
        }
        return Headers(out)
    }

    private fun joinLines(lines: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(lines.sumOf { it.size + 1 })
        lines.forEachIndexed { i, l ->
            if (i > 0) out.write('\n'.code)
            out.write(l)
        }
        return out.toByteArray()
    }

    /** Decode a MIME entity (transfer encoding + charset + format=flowed) to text. */
    fun decodeEntity(headers: Headers, body: ByteArray): String {
        val ct = ContentType.parse(headers["Content-Type"])
        if (ct.isMultipart) return decodeMultipart(ct, body)
        if (!ct.isText) return "[${ct.type} omitted]"

        val cte = headers["Content-Transfer-Encoding"]?.trim()?.lowercase().orEmpty()
        val bytes = when (cte) {
            "quoted-printable" -> decodeQuotedPrintable(body)
            "base64" -> runCatching { Base64.getMimeDecoder().decode(body) }.getOrDefault(body)
            else -> body
        }
        val text = Text.decodeBytes(bytes, Text.charsetOrNull(ct.charset)).replace("\r\n", "\n")
        return if (ct.params["format"].equals("flowed", ignoreCase = true)) {
            Flowed.unflow(text, delsp = ct.params["delsp"].equals("yes", ignoreCase = true))
        } else {
            text
        }
    }

    private fun decodeMultipart(ct: ContentType, body: ByteArray): String {
        val boundary = ct.params["boundary"] ?: return Text.decodeBytes(body)
        val text = String(body, Charsets.ISO_8859_1) // byte-preserving
        val parts = ArrayList<List<String>>()
        var current: MutableList<String>? = null
        for (line in text.split('\n')) {
            val l = line.trimEnd('\r')
            when {
                l == "--$boundary--" -> { current?.let { parts += it }; current = null; break }
                l == "--$boundary" -> { current?.let { parts += it }; current = ArrayList() }
                else -> current?.add(line)
            }
        }
        current?.let { parts += it }

        val decoded = parts.map { partLines ->
            val bytesLines = partLines.map { it.toByteArray(Charsets.ISO_8859_1) }
            val split = bytesLines.indexOfFirst { it.isEmpty() }
            val h = parseHeaders(if (split < 0) bytesLines else bytesLines.subList(0, split))
            val b = if (split < 0) emptyList() else bytesLines.subList(split + 1, bytesLines.size)
            ContentType.parse(h["Content-Type"]) to (h to joinLines(b))
        }
        val chosen = decoded.firstOrNull { it.first.type == "text/plain" }
            ?: decoded.firstOrNull { it.first.isText || it.first.isMultipart }
            ?: return "[non-text content omitted]"
        return decodeEntity(chosen.second.first, chosen.second.second)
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

/** Splits a body into plain text, quoted blocks and the signature, for display. */
object BodySegments {
    enum class Kind { TEXT, QUOTE, SIGNATURE }
    data class Segment(val kind: Kind, val lines: List<String>) {
        val text: String get() = lines.joinToString("\n")
    }

    fun split(body: String): List<Segment> {
        val lines = body.split('\n')
        val sigAt = lines.indexOfLast { it == "-- " || it == "--" }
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
        val quoted = content.joinToString("\n") { l ->
            when {
                l.startsWith(">") -> ">$l"
                l.isEmpty() -> ">"
                else -> "> $l"
            }
        }
        return "${parent.author} wrote:\n$quoted\n\n"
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

    /** Build the raw article (headers + body). Message-ID is left to the server. */
    fun build(
        id: Identity,
        newsgroups: List<String>,
        subject: String,
        body: String,
        references: List<String> = emptyList(),
        date: java.util.Date = java.util.Date(),
    ): String {
        require(id.email.isNotBlank()) { "An e-mail address is required in From" }
        require(newsgroups.isNotEmpty()) { "At least one newsgroup is required" }
        val h = StringBuilder()
        fun header(k: String, v: String) { h.append(k).append(": ").append(v).append('\n') }

        header("From", Addresses.format(id.name, id.email))
        header("Newsgroups", newsgroups.joinToString(","))
        header("Subject", MimeWords.encode(subject.trim().ifEmpty { "(no subject)" }))
        header("Date", Dates.format(date))
        if (references.isNotEmpty()) header("References", trimReferences(references).joinToString("\n "))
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
