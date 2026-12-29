/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** How the connection to the server is protected. */
enum class Security { TLS, STARTTLS, NONE }

/** The server answered with an error code (as opposed to a network failure). */
class NntpException(val code: Int, message: String) : IOException(message)

data class Response(val code: Int, val text: String)

/** One line of LIST ACTIVE. */
data class ActiveGroup(val name: String, val high: Long, val low: Long, val status: String) {
    /** "y" = posting allowed, "m" = moderated (posts go to the moderator), "n" = no posting. */
    val postingAllowed: Boolean get() = status.startsWith("y") || status.startsWith("m")
}

/** Answer to GROUP. */
data class GroupStatus(val count: Long, val low: Long, val high: Long, val name: String)

/**
 * Minimal, blocking NNTP client (RFC 3977, RFC 4643, RFC 4642).
 *
 * Text only: it fetches overview lines and single articles, and posts plain text.
 * Not thread-safe: use one instance per thread (the repository serialises access).
 */
class NntpClient(
    private val host: String,
    private val port: Int,
    private val security: Security,
    private val timeoutMs: Int = 20_000,
    private val sslFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val hostnameVerifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
) : Closeable {

    private var socket: Socket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream

    /** If set, the client authenticates automatically when the server answers 480. */
    var credentials: Pair<String, String>? = null

    /** Protocol trace (passwords are masked). Handy for a diagnostics screen. */
    var log: ((String) -> Unit)? = null

    var postingAllowed = false
        private set
    var capabilities: Set<String> = emptySet()
        private set
    var authenticated = false
        private set

    val isConnected: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } ?: false

    fun connect() {
        val raw = Socket()
        raw.connect(InetSocketAddress(host, port), timeoutMs)
        raw.soTimeout = timeoutMs
        attach(if (security == Security.TLS) wrapTls(raw) else raw)

        val greeting = readResponse()
        postingAllowed = when (greeting.code) {
            200 -> true
            201 -> false
            else -> {
                close()
                throw NntpException(greeting.code, "Unexpected greeting: ${greeting.text}")
            }
        }
        capabilities = fetchCapabilities()

        if (security == Security.STARTTLS) {
            val r = send("STARTTLS")
            if (r.code != 382) throw NntpException(r.code, "Server refused STARTTLS: ${r.text}")
            attach(wrapTls(socket!!))
            capabilities = fetchCapabilities()
        }

        // Old servers (or ones without CAPABILITIES) may still need MODE READER.
        if (capabilities.isEmpty() || ("MODE-READER" in capabilities && "READER" !in capabilities)) {
            val r = send("MODE READER")
            when (r.code) {
                200 -> postingAllowed = true
                201 -> postingAllowed = false
            }
        }
    }

    fun authenticate(user: String, pass: String) {
        var r = send("AUTHINFO USER $user")
        if (r.code == 381) r = send("AUTHINFO PASS $pass")
        if (r.code != 281) throw NntpException(r.code, "Authentication rejected: ${r.text}")
        authenticated = true
        credentials = user to pass
        // Capabilities can change after authentication (e.g. POST appears).
        capabilities = runCatching { fetchCapabilities() }.getOrDefault(capabilities)
    }

    /** LIST ACTIVE, falling back to plain LIST on very old servers. */
    fun listActive(): List<ActiveGroup> {
        var r = exec("LIST ACTIVE")
        if (r.code == 500 || r.code == 501) r = exec("LIST")
        expect(r, 215)
        return readMultiline().mapNotNull { parseActive(Text.decodeBytes(it)) }
    }

    /** LIST NEWSGROUPS: group name → description. Empty if the server does not support it. */
    fun listNewsgroups(): Map<String, String> {
        val r = exec("LIST NEWSGROUPS")
        if (r.code != 215) return emptyMap()
        val out = HashMap<String, String>()
        for (line in readMultiline()) {
            val s = Text.decodeBytes(line).trim()
            val i = s.indexOfFirst { it == ' ' || it == '\t' }
            if (i <= 0) continue
            out[s.substring(0, i)] = MimeWords.decode(s.substring(i).trim())
        }
        return out
    }

    fun group(name: String): GroupStatus {
        val r = exec("GROUP $name")
        expect(r, 211)
        val p = r.text.trim().split(Regex("\\s+"))
        if (p.size < 3) throw NntpException(r.code, "Malformed GROUP reply: ${r.text}")
        return GroupStatus(
            count = p[0].toLongOrNull() ?: 0,
            low = p[1].toLongOrNull() ?: 0,
            high = p[2].toLongOrNull() ?: 0,
            name = p.getOrElse(3) { name },
        )
    }

    /** Overview lines (headers only) for an article-number range of the current group. */
    fun overview(low: Long, high: Long): List<Overview> {
        if (high < low) return emptyList()
        val useOver = "OVER" in capabilities
        var r = exec(if (useOver) "OVER $low-$high" else "XOVER $low-$high")
        if (useOver && (r.code == 500 || r.code == 501)) r = exec("XOVER $low-$high")
        if (r.code == 420 || r.code == 423) return emptyList()
        expect(r, 224)
        return readMultiline().mapNotNull { OverviewParser.parse(it) }
    }

    /** Fetch one article by Message-ID ("<...>") or by number in the current group. */
    fun article(id: String): Article {
        val r = exec("ARTICLE $id")
        expect(r, 220)
        return ArticleParser.parse(readMultiline())
    }

    /** Post an article. [raw] is headers + blank line + body, with "\n" or "\r\n" line ends. */
    fun post(raw: String) {
        val r = exec("POST")
        if (r.code != 340) throw NntpException(r.code, "Posting not allowed: ${r.text}")
        val sb = StringBuilder(raw.length + 64)
        for (line in raw.replace("\r\n", "\n").trimEnd('\n').split('\n')) {
            if (line.startsWith(".")) sb.append('.') // dot-stuffing
            sb.append(line).append("\r\n")
        }
        sb.append(".\r\n")
        log?.invoke("> [article, ${sb.length} bytes]")
        output.write(sb.toString().toByteArray(Charsets.UTF_8))
        output.flush()
        val done = readResponse()
        if (done.code != 240) throw NntpException(done.code, "Post rejected: ${done.text}")
    }

    override fun close() {
        val s = socket ?: return
        socket = null
        runCatching {
            if (!s.isClosed) {
                output.write("QUIT\r\n".toByteArray())
                output.flush()
            }
        }
        runCatching { s.close() }
    }

    // ---------------------------------------------------------------- internals

    private fun attach(s: Socket) {
        socket = s
        input = BufferedInputStream(s.getInputStream(), 16 * 1024)
        output = BufferedOutputStream(s.getOutputStream(), 8 * 1024)
    }

    private fun wrapTls(s: Socket): Socket {
        val ssl = sslFactory.createSocket(s, host, port, true) as SSLSocket
        ssl.soTimeout = timeoutMs
        ssl.startHandshake()
        if (!hostnameVerifier.verify(host, ssl.session)) {
            runCatching { ssl.close() }
            throw IOException("TLS certificate does not match $host")
        }
        return ssl
    }

    private fun fetchCapabilities(): Set<String> {
        val r = send("CAPABILITIES")
        if (r.code != 101) return emptySet()
        return readMultiline().mapNotNull { line ->
            Text.decodeBytes(line).trim().split(' ', '\t').firstOrNull()
                ?.uppercase()?.takeIf { it.isNotEmpty() }
        }.toSet()
    }

    /** Send a command, authenticating and retrying once if the server asks for it. */
    private fun exec(cmd: String): Response {
        val r = send(cmd)
        val creds = credentials
        if (r.code == 480 && creds != null && !authenticated) {
            authenticate(creds.first, creds.second)
            return send(cmd)
        }
        return r
    }

    private fun send(cmd: String): Response {
        if (socket == null) throw IOException("Not connected")
        log?.invoke("> " + if (cmd.startsWith("AUTHINFO PASS")) "AUTHINFO PASS ****" else cmd)
        output.write((cmd + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
        return readResponse()
    }

    private fun expect(r: Response, code: Int) {
        if (r.code != code) throw NntpException(r.code, "${r.code} ${r.text}")
    }

    private fun readResponse(): Response {
        val line = readLineBytes() ?: throw IOException("Connection closed by server")
        val s = Text.decodeBytes(line)
        log?.invoke("< $s")
        val code = s.take(3).toIntOrNull() ?: throw IOException("Invalid response: $s")
        return Response(code, if (s.length > 4) s.substring(4) else "")
    }

    /** Lines of a multi-line block, without the final "." and with dot-stuffing undone. */
    private fun readMultiline(): List<ByteArray> {
        val lines = ArrayList<ByteArray>()
        val dot = '.'.code.toByte()
        while (true) {
            val l = readLineBytes() ?: throw IOException("Connection lost in the middle of a reply")
            if (l.size == 1 && l[0] == dot) break
            lines += if (l.isNotEmpty() && l[0] == dot) l.copyOfRange(1, l.size) else l
        }
        return lines
    }

    /** One line as raw bytes, without CRLF. Null at end of stream. */
    private fun readLineBytes(): ByteArray? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toByteArray()
            if (b == '\n'.code) break
            buf.write(b)
        }
        val arr = buf.toByteArray()
        return if (arr.isNotEmpty() && arr[arr.size - 1] == '\r'.code.toByte()) arr.copyOf(arr.size - 1) else arr
    }

    companion object {
        fun parseActive(line: String): ActiveGroup? {
            val p = line.trim().split(Regex("\\s+"))
            if (p.size < 3 || p[0].isEmpty()) return null
            return ActiveGroup(
                name = p[0],
                high = p[1].toLongOrNull() ?: 0,
                low = p[2].toLongOrNull() ?: 0,
                status = p.getOrElse(3) { "y" },
            )
        }
    }
}
