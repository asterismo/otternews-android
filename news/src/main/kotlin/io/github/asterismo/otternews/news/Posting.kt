/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom

/** Lo que hace falta para escribir: corte de renglones, identificadores y envío sin duplicar. */
object Posting {
    const val WIDTH = 72
    private val random = SecureRandom()
    private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"

    /** Corta en espacios los renglones largos. Las citas, la firma y las palabras largas quedan enteras. */
    fun wrap(text: String, width: Int = WIDTH): String {
        var signature = false
        return text.split('\n').joinToString("\n") { line ->
            if (line == "-- ") signature = true
            if (signature || line.startsWith(">")) line else wrapLine(line, width)
        }
    }

    private fun wrapLine(line: String, width: Int): String {
        val out = StringBuilder()
        var p = 0
        while (line.codePointCount(p, line.length) > width) {
            val limit = line.offsetByCodePoints(p, width)
            var cut = line.lastIndexOf(' ', limit)
            if (cut <= p) cut = line.indexOf(' ', limit)
            if (cut < 0) break
            out.append(line, p, cut).append('\n')
            p = cut + 1
        }
        return out.append(line, p, line.length).toString()
    }

    /** ¿Hay algo además de la cita y de su «Fulano escribió:»? */
    fun hasOwnText(body: String): Boolean = body.lines().any { l ->
        val t = l.trim()
        t.isNotEmpty() && !t.startsWith(">") && !isAttribution(t)
    }

    private fun isAttribution(line: String): Boolean =
        listOf(Words.current.wrote.substringAfter("%s", "").substringAfter("%1\$s").trim(), "escribió:", "wrote:")
            .any { it.isNotEmpty() && line.endsWith(it) }

    /** «a, b c» son tres grupos. */
    fun groups(text: String): List<String> = text.split(',', ' ', '\t', '\n').filter { it.isNotEmpty() }.distinct()

    /** Uno propio y único: con él, un reintento no publica dos veces. */
    fun messageId(email: String): String {
        val domain = email.substringAfterLast('@', "").trim().lowercase()
            .takeIf { d -> d.isNotEmpty() && d.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' } } ?: "otternews.invalid"
        return "<" + String(CharArray(24) { DIGITS[random.nextInt(DIGITS.length)] }) + "@$domain>"
    }

    /**
     * Publica [raw], que lleva el Message-ID [id]. Si la conexión se corta y no se sabe si llegó, se fija
     * con [reconnect] antes de mandarlo de nuevo. [retry] es si ya se había intentado antes.
     */
    fun send(client: NntpClient, raw: String, id: String, retry: Boolean, reconnect: () -> NntpClient) {
        try {
            if (retry && client.exists(id)) return
            post(client, raw)
        } catch (e: NntpException) {
            throw e
        } catch (_: IOException) {
            val again = reconnect()
            if (!again.exists(id)) post(again, raw)
        }
    }

    private fun post(client: NntpClient, raw: String) {
        try {
            client.post(raw)
        } catch (e: NntpException) {
            // «Repetido» quiere decir que el anterior sí había llegado.
            val said = e.message.orEmpty()
            if (e.code != 441 || !(said.contains("duplicate", ignoreCase = true) || Regex("""\b435\b""").containsMatchIn(said))) throw e
        }
    }

    /** La dirección para contestarle en privado al autor, o null si no dejó una que sirva. */
    fun replyAddress(parent: Article): String? =
        listOf(parent.headers.decoded("Reply-To").orEmpty(), parent.from).map { Addresses.address(it) }
            .firstOrNull { Regex("""[^\s@<>]+@[^\s@<>]+""").matches(it) && !it.endsWith(".invalid", ignoreCase = true) }

    /** Un correo al autor con el asunto y la cita. */
    fun mailto(parent: Article): String? {
        val to = replyAddress(parent) ?: return null
        var quote = Replies.quote(parent)
        if (quote.length > MAX_MAIL_QUOTE) quote = quote.take(MAX_MAIL_QUOTE).substringBeforeLast('\n') + "\n\n"
        return "mailto:" + encode(to).replace("%40", "@") + "?subject=" + encode(Replies.subject(parent.subject)) +
            "&body=" + encode(quote.replace("\n", "\r\n"))
    }

    private const val MAX_MAIL_QUOTE = 20_000

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
