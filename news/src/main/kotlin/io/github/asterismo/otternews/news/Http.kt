/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.IDN
import java.net.URI
import java.net.URL
import java.util.zip.GZIPInputStream

/** El servidor contestó otra cosa que 200 o 304. */
class HttpException(val status: Int) : IOException("HTTP $status")

class BadAddressException(val address: String) : IOException("Invalid address: $address")

/** Una dirección https que manda a una sin cifrar. */
class InsecureRedirectException(val address: String) : IOException("Redirected to $address")

class TooLargeException : IOException("Too large")

class NotAFeedException(val address: String) : IOException("Not a feed: $address")

/** Lo que se bajó. [body] es null si no cambió. [url] es la dirección final. */
class HttpResponse(val url: String, val body: ByteArray?, val charset: String?, val etag: String?, val lastModified: String?)

/** Baja canales. Los certificados se verifican siempre, con los del sistema. */
class Http(private val log: NetLog = NetLog(), private val timeoutMs: Int = 30_000) {

    /** Con [allowPlain], una dirección https puede terminar en una sin cifrar: solo al agregar, donde se avisa. */
    fun get(address: String, etag: String? = null, lastModified: String? = null, allowPlain: Boolean = false): HttpResponse {
        var url = normalize(address)
        val who = url.host
        var conditional = true
        repeat(MAX_REDIRECTS + 1) {
            val c = url.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.setRequestProperty("User-Agent", PostBuilder.USER_AGENT)
                c.setRequestProperty("Accept", ACCEPT)
                c.setRequestProperty("Accept-Encoding", "gzip")
                if (conditional) {
                    if (!etag.isNullOrEmpty()) c.setRequestProperty("If-None-Match", etag)
                    if (!lastModified.isNullOrEmpty()) c.setRequestProperty("If-Modified-Since", lastModified)
                }
                // Sin lo que va después del «?», que puede ser una clave.
                log.sent(who, url.protocol.uppercase(), "GET ${url.host}${url.path}")
                val status = c.responseCode
                log.received(who, url.protocol.uppercase(), status.toString())
                val to = c.getHeaderField("Location")
                when {
                    status == 304 -> return HttpResponse(url.toString(), null, null, etag, lastModified)
                    status in 300..399 && to != null -> {
                        val next = normalize(Html.absolute(url.toString(), to))
                        if (url.protocol == "https" && next.protocol != "https" && !allowPlain) throw InsecureRedirectException(next.toString())
                        url = next
                        conditional = false
                    }
                    status != 200 -> throw HttpException(status)
                    else -> {
                        val gzip = c.contentEncoding.orEmpty().contains("gzip", ignoreCase = true)
                        val body = (if (gzip) GZIPInputStream(c.inputStream) else c.inputStream).use { read(it) }
                        log.content(LogKind.RECV, who, url.protocol.uppercase(), body.size.toLong())
                        val charset = CHARSET.find(c.contentType.orEmpty())?.groupValues?.get(1)
                        return HttpResponse(url.toString(), body, charset, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
                    }
                }
            } catch (e: IOException) {
                log.error(who, url.protocol.uppercase(), e.message ?: e.javaClass.simpleName)
                throw e
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    class Probe(val url: String, val feed: Feed) {
        val encrypted: Boolean get() = url.startsWith("https:", ignoreCase = true)
    }

    /** Acepta la dirección del canal o la de una página que lo anuncie. Sin «https://», se prueba primero cifrado. */
    fun probe(typed: String): Probe {
        val guessed = "://" !in typed
        val address = if (guessed) "https://${typed.trim()}" else typed.trim()
        var r = try {
            get(address, allowPlain = true)
        } catch (e: IOException) {
            if (!guessed || e is HttpException || e is BadAddressException) throw e
            get("http://${typed.trim()}", allowPlain = true)
        }
        var text = Xml.decode(r.body ?: ByteArray(0), r.charset)
        FeedParser.parse(text, r.url)?.let { return Probe(r.url, it) }
        val found = FeedParser.discover(text, r.url) ?: throw NotAFeedException(r.url)
        r = get(found, allowPlain = true)
        text = Xml.decode(r.body ?: ByteArray(0), r.charset)
        return Probe(r.url, FeedParser.parse(text, r.url) ?: throw NotAFeedException(r.url))
    }

    private fun read(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > MAX_BODY) throw TooLargeException()
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 5

        /** Un canal más grande no es un canal. */
        private const val MAX_BODY = 8 * 1024 * 1024
        private const val ACCEPT = "application/rss+xml, application/atom+xml, application/rdf+xml;q=0.9, " +
            "application/xml;q=0.9, text/xml;q=0.9, text/html;q=0.5, */*;q=0.1"
        private val CHARSET = Regex("""charset\s*=\s*"?([\w.:-]+)""", RegexOption.IGNORE_CASE)
        private val PARTS = Regex("""(https?)://([^/?#@\s]+)([/?][^#]*)?(#.*)?""", RegexOption.IGNORE_CASE)

        /** La dirección lista para pedir: el nombre en ASCII y los espacios y tildes con «%». */
        fun normalize(address: String): URL {
            val m = PARTS.matchEntire(address.trim()) ?: throw BadAddressException(address)
            val (scheme, authority, rest) = m.destructured
            return try {
                val host = authority.replace(Regex(""":\d+$"""), "")
                val name = if (host.startsWith("[")) host else IDN.toASCII(host)
                val path = if (rest.startsWith("/")) rest else "/$rest"
                URL(URI("${scheme.lowercase()}://$name${authority.removePrefix(host)}${path.replace(" ", "%20")}").toASCIIString())
            } catch (_: Exception) {
                throw BadAddressException(address)
            }
        }
    }
}
