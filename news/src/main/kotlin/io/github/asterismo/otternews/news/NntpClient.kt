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
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** The server answered with an error code (as opposed to a network failure). */
class NntpException(val code: Int, message: String) : IOException(message)

/** El puerto habla NNTP pero no ofrece cifrado, ni directo ni con STARTTLS. No se sigue. */
class NoEncryptionException(message: String) : IOException(message)

data class Response(val code: Int, val text: String)

/** One line of LIST ACTIVE. */
data class ActiveGroup(val name: String, val high: Long, val low: Long, val status: String) {
    /** "y" = posting allowed, "m" = moderated (posts go to the moderator), "n" = no posting. */
    val postingAllowed: Boolean get() = status.startsWith("y") || status.startsWith("m")
}

/** Answer to GROUP. */
data class GroupStatus(val count: Long, val low: Long, val high: Long, val name: String)

/**
 * Minimal, blocking NNTP client (RFC 3977, RFC 4643, RFC 4642). Always encrypted.
 *
 * Text only: it fetches overview lines and single articles, and posts plain text.
 * Not thread-safe: use one instance per thread (the repository serialises access).
 */
class NntpClient(
    private val host: String,
    private val port: Int,
    /** Lo que se eligió, y después de [connect] lo que terminó andando. */
    security: Security,
    private val accepted: String? = null,
    private val log: NetLog = NetLog(),
    private val who: String = host,
    private val timeoutMs: Int = 20_000,
    private val probeTimeoutMs: Int = 10_000,
    private val trust: X509TrustManager = Tls.systemTrust(),
) : Closeable {

    var security: Security = security
        private set

    private var socket: Socket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream

    /** If set, the client authenticates automatically when the server answers 480. */
    var credentials: Pair<String, String>? = null

    var postingAllowed = false
        private set
    var capabilities: Set<String> = emptySet()
        private set
    var authenticated = false
        private set

    val isConnected: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } ?: false

    /**
     * Conecta y cifra. Si el puerto no habla lo que se eligió se prueba el otro cifrado,
     * como en el escritorio, y nunca se sigue sin cifrar.
     */
    fun connect() {
        try {
            when (security) {
                Security.TLS -> connectTls(mayFallBack = true)
                Security.STARTTLS -> connectStartTls()
            }
        } catch (e: IOException) {
            log.error(who, "TLS", e.message ?: e.javaClass.simpleName)
            close()
            throw e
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
        // Un salto de línea en el usuario o la contraseña sería otro comando.
        if ((user + pass).any { it == '\r' || it == '\n' || it == '\u0000' }) throw NntpException(481, "Invalid credentials")
        if (socket !is SSLSocket) throw NoEncryptionException("Not encrypted")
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
    fun article(id: String): Article = ArticleParser.parse(raw(id))

    /** El artículo como llegó, con «\n». Lo que pase de [MAX_ARTICLE] se descarta: es un binario. */
    fun raw(id: String): ByteArray {
        val r = exec("ARTICLE $id")
        expect(r, 220)
        return ArticleParser.join(readMultiline(MAX_ARTICLE))
    }

    /** ¿El servidor ya tiene este Message-ID? */
    fun exists(id: String): Boolean = exec("STAT $id").code == 223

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
        val bytes = sb.toString().toByteArray(Charsets.UTF_8)
        log.content(LogKind.SEND, who, NNTP, bytes.size.toLong())
        output.write(bytes)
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

    private fun open(): Socket {
        log.info(who, NNTP, "$host:$port")
        return Tls.open(host, port, timeoutMs)
    }

    private fun encrypt(raw: Socket) {
        val s = Tls.wrap(raw, host, accepted, trust)
        log.info(who, "TLS", "${s.session.protocol} ${s.session.cipherSuite}")
        attach(s)
    }

    private fun connectTls(mayFallBack: Boolean) {
        try {
            encrypt(open())
        } catch (e: UntrustedCertificateException) {
            throw e
        } catch (e: IOException) {
            // ¿El puerto habla NNTP sin TLS directo, como el 119? Entonces se sigue con STARTTLS.
            if (!mayFallBack || socket != null) throw e
            val raw = runCatching { open() }.getOrNull() ?: throw e
            attach(raw)
            raw.soTimeout = probeTimeoutMs
            if (runCatching { greeting() }.isFailure) throw e
            raw.soTimeout = timeoutMs
            startTls(raw)
            return
        }
        greeting()
        capabilities = fetchCapabilities()
    }

    private fun connectStartTls() {
        val raw = open()
        attach(raw)
        // Un puerto de TLS directo no saluda: espera la negociación.
        raw.soTimeout = probeTimeoutMs
        try {
            greeting()
        } catch (e: SocketTimeoutException) {
            socket = null
            runCatching { raw.close() }
            connectTls(mayFallBack = false)
            security = Security.TLS
            return
        }
        raw.soTimeout = timeoutMs
        startTls(raw)
    }

    private fun startTls(raw: Socket) {
        capabilities = fetchCapabilities()
        if (capabilities.isNotEmpty() && "STARTTLS" !in capabilities) {
            throw NoEncryptionException("No encryption on port $port")
        }
        val r = send("STARTTLS")
        if (r.code != 382) throw NoEncryptionException("${r.code} ${r.text}")
        // Lo que haya llegado de más en claro se descarta: attach() empieza con un búfer nuevo.
        encrypt(raw)
        capabilities = fetchCapabilities()
        security = Security.STARTTLS
    }

    private fun greeting() {
        val r = readResponse()
        if (r.code != 200 && r.code != 201) throw NntpException(r.code, "${r.code} ${r.text}")
        postingAllowed = r.code == 200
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
        require(cmd.none { it == '\r' || it == '\n' }) { "Line break in a command" }
        log.sent(who, NNTP, cmd)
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
        log.received(who, NNTP, s)
        val code = s.take(3).toIntOrNull() ?: throw IOException("Invalid response: $s")
        return Response(code, if (s.length > 4) s.substring(4) else "")
    }

    /** Lines of a multi-line block, without the final "." and with dot-stuffing undone. */
    private fun readMultiline(limit: Long = Long.MAX_VALUE): List<ByteArray> {
        val lines = ArrayList<ByteArray>()
        val dot = '.'.code.toByte()
        var size = 0L
        while (true) {
            val l = readLineBytes() ?: throw IOException("Connection lost in the middle of a reply")
            if (l.size == 1 && l[0] == dot) break
            size += l.size + 2
            if (size > limit) continue
            lines += if (l.isNotEmpty() && l[0] == dot) l.copyOfRange(1, l.size) else l
        }
        log.content(LogKind.RECV, who, NNTP, size)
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
        private const val NNTP = "NNTP"

        /** Entra en una fila de la base de datos de Android. */
        const val MAX_ARTICLE = 1_000_000L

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
