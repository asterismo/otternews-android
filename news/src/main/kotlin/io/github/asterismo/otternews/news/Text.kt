/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

object Text {
    private val fallback: Charset =
        runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

    /** Decode bytes with [charset]; if none is given, try strict UTF-8 and fall back to Windows-1252. */
    fun decodeBytes(b: ByteArray, charset: Charset? = null): String {
        if (charset != null) return String(b, charset)
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            dec.decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, fallback)
        }
    }

    fun charsetOrNull(name: String?): Charset? {
        val n = name?.trim()?.trim('"')?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Charset.forName(n) }.getOrNull()
    }
}

/** RFC 2047 encoded words ("=?UTF-8?B?...?="), decoding and encoding. */
object MimeWords {
    private val word = Regex("""=\?([^?\s]+)\?([BbQq])\?([^?\s]*)\?=""")

    fun decode(s: String): String {
        if (!s.contains("=?")) return s
        val out = StringBuilder(s.length)
        val pending = ByteArrayOutputStream()
        var pendingCs: Charset? = null
        var pos = 0

        fun flush() {
            val cs = pendingCs ?: return
            out.append(String(pending.toByteArray(), cs))
            pending.reset()
            pendingCs = null
        }

        for (m in word.findAll(s)) {
            val between = s.substring(pos, m.range.first)
            val cs = Text.charsetOrNull(m.groupValues[1].substringBefore('*'))
            val bytes = if (cs == null) null else runCatching {
                if (m.groupValues[2].equals("B", ignoreCase = true)) {
                    Base64.getMimeDecoder().decode(m.groupValues[3])
                } else {
                    qDecode(m.groupValues[3])
                }
            }.getOrNull()

            if (cs == null || bytes == null) {
                flush()
                out.append(between).append(m.value)
            } else {
                // Whitespace between two encoded words is dropped (RFC 2047 §6.2).
                // Consecutive words in the same charset are joined as bytes first, so a
                // multi-byte character split across two words still decodes correctly.
                if (pendingCs != null && between.isBlank()) {
                    if (pendingCs != cs) flush()
                } else {
                    flush()
                    out.append(between)
                }
                pendingCs = cs
                pending.write(bytes)
            }
            pos = m.range.last + 1
        }
        flush()
        out.append(s.substring(pos))
        return out.toString()
    }

    private fun qDecode(s: String): ByteArray {
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '_' -> out.write(' '.code)
                c == '=' && i + 2 < s.length -> {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) {
                        out.write(v); i += 2
                    } else {
                        out.write('='.code)
                    }
                }
                else -> out.write(c.code and 0xFF)
            }
            i++
        }
        return out.toByteArray()
    }

    /** Encode a header value as UTF-8 "B" words if it is not plain ASCII; folds long values. */
    fun encode(s: String): String {
        if (s.all { it.code in 0x20..0x7E }) return s
        val words = ArrayList<String>()
        val chunk = StringBuilder()
        var chunkBytes = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val len = Character.charCount(cp)
            val piece = s.substring(i, i + len)
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            // 45 bytes → 60 base64 chars, + 12 for "=?UTF-8?B??=" stays under 75.
            if (chunkBytes + pieceBytes > 45 && chunk.isNotEmpty()) {
                words += b64Word(chunk.toString())
                chunk.setLength(0)
                chunkBytes = 0
            }
            chunk.append(piece)
            chunkBytes += pieceBytes
            i += len
        }
        if (chunk.isNotEmpty()) words += b64Word(chunk.toString())
        return words.joinToString("\n ")
    }

    private fun b64Word(s: String) =
        "=?UTF-8?B?" + Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8)) + "?="
}

object Dates {
    private val formats = listOf(
        "EEE, d MMM yyyy HH:mm:ss Z",
        "d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm Z",
        "d MMM yyyy HH:mm Z",
        "EEE, d MMM yy HH:mm:ss Z",
        "d MMM yy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss z",
        "d MMM yyyy HH:mm:ss z",
    )
    private val comment = Regex("""\([^)]*\)""")
    private val spaces = Regex("""\s+""")
    private val utcZone = Regex("""\s(UT|GMT|UTC|Z)$""", RegexOption.IGNORE_CASE)

    /** Parse an RFC 5322 date (as found on Usenet, i.e. sloppily). Returns epoch ms, or 0. */
    fun parse(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        var t = comment.replace(s, " ")
        t = spaces.replace(t, " ").trim()
        t = utcZone.replace(t, " +0000")
        for (f in formats) {
            try {
                val sdf = SimpleDateFormat(f, Locale.US)
                sdf.isLenient = false
                val d = sdf.parse(t)
                if (d != null) return d.time
            } catch (e: Exception) {
                // try the next format
            }
        }
        return 0
    }

    fun format(d: Date): String = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(d)
}

object Addresses {
    private val angle = Regex("""^\s*(.*?)\s*<([^>]*)>\s*$""")
    private val paren = Regex("""^\s*([^\s(]+)\s*\((.*)\)\s*$""")

    /** "Ana <ana@x>" → "Ana", "ana@x (Ana)" → "Ana", "ana@x" → "ana". */
    fun displayName(from: String): String {
        val decoded = MimeWords.decode(from).trim()
        angle.matchEntire(decoded)?.let { m ->
            val name = m.groupValues[1].trim().trim('"').trim()
            return name.ifEmpty { m.groupValues[2].substringBefore('@') }
        }
        paren.matchEntire(decoded)?.let { m ->
            val name = m.groupValues[2].trim()
            return name.ifEmpty { m.groupValues[1].substringBefore('@') }
        }
        return decoded.substringBefore('@').ifEmpty { decoded }
    }

    /** "Ana <ana@x>" → "ana@x". */
    fun address(from: String): String {
        val decoded = MimeWords.decode(from).trim()
        angle.matchEntire(decoded)?.let { return it.groupValues[2].trim() }
        paren.matchEntire(decoded)?.let { return it.groupValues[1] }
        return decoded
    }

    /** Build a From value: quoted/encoded display name plus address. */
    fun format(name: String, email: String): String {
        val n = name.trim()
        if (n.isEmpty()) return email.trim()
        val shown = when {
            n.any { it.code > 0x7E || it.code < 0x20 } -> MimeWords.encode(n)
            n.any { it in "()<>@,;:\\\".[]" } -> "\"" + n.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            else -> n
        }
        return "$shown <${email.trim()}>"
    }
}
