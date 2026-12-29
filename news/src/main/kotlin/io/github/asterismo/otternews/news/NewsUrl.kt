/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.net.URLDecoder

/** Un enlace a un grupo o a un mensaje de Usenet (RFC 5538). */
data class NewsUrl(
    /** null: en cualquiera de los servidores. */
    val host: String?,
    val port: Int?,
    val tls: Boolean,
    val group: String?,
    /** Con sus «<>». */
    val messageId: String?,
) {
    companion object {
        private val SERVER = Regex("""//([^/?#]*)(?:/(.*))?""")
        private val GROUP = Regex("""[A-Za-z0-9_+.-]+""")

        /** news:grupo, news:mensaje@sitio, news://servidor/grupo o nntp://servidor/grupo/123. null si no es nada de eso. */
        fun parse(url: String): NewsUrl? {
            val scheme = url.substringBefore(':', "").lowercase()
            if (scheme !in listOf("news", "nntp", "nntps", "snews")) return null
            val rest = url.substringAfter(':').substringBefore('#').trim()
            val m = SERVER.matchEntire(rest)
            val at = m?.groupValues?.get(1)?.substringAfterLast('@').orEmpty()
            val path = decode(m?.groupValues?.get(2) ?: rest.takeIf { m == null }.orEmpty())
            val host = at.substringBeforeLast(':').trim('[', ']').ifEmpty { null }
            val port = at.substringAfterLast(':', "").toIntOrNull()?.takeIf { it in 1..65535 }
            val tls = scheme == "nntps" || scheme == "snews"
            val id = path.trim('<', '>')
            return when {
                id.isEmpty() || id == "*" -> if (host == null) null else NewsUrl(host, port, tls, null, null)
                '@' in id -> if (id.any { it.isWhitespace() || it.isISOControl() || it == '<' || it == '>' }) null else NewsUrl(host, port, tls, null, "<$id>")
                // El número de un mensaje es de cada servidor: se abre el grupo.
                else -> path.substringBefore('/').takeIf { GROUP.matches(it) }?.let { NewsUrl(host, port, tls, it, null) }
            }
        }

        private fun decode(s: String): String =
            runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
