/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Tiny scripted NNTP server for tests: one group, a few articles, optional auth.
 * Speaks just enough RFC 3977 for the client, with real TLS. The certificate is for «localhost».
 */
class FakeNntpServer(
    private val articles: List<String>, // raw articles, "\n" line ends; article number = index + 1
    private val requireAuthForPost: Boolean = true,
    private val user: String = "ana",
    private val pass: String = "secreto",
    private val security: Security = Security.STARTTLS,
    private val offerStartTls: Boolean = true,
    private val inject: String = "",
    /** Corta la conexión la primera vez que recibe un mensaje, después de guardarlo o sin guardarlo. */
    private val dropAfterPost: Boolean? = null,
) : AutoCloseable {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort
    @Volatile private var dropped = false
    val posted: MutableList<String> = CopyOnWriteArrayList()
    val commands: MutableList<String> = CopyOnWriteArrayList()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(s) } }
            }
        }
    }

    private fun tls(s: Socket): SSLSocket = (context.socketFactory.createSocket(s, null, s.port, true) as SSLSocket).apply {
        useClientMode = false
        startHandshake()
    }

    private fun handle(raw: Socket) = raw.use {
        var s = if (security == Security.TLS) tls(raw) else raw
        var input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        var out = s.getOutputStream()
        var authed = false
        var pendingUser: String? = null
        out.line("200 fake.tilde ready, posting allowed")
        while (true) {
            val cmd = input.readLine() ?: break
            commands += cmd
            val word = cmd.substringBefore(' ').uppercase()
            val arg = cmd.substringAfter(' ', "")
            when (word) {
                "CAPABILITIES" -> out.block("101 Capability list:", listOfNotNull(
                    "VERSION 2", "READER", "OVER", "POST", "LIST ACTIVE NEWSGROUPS",
                    if (s is SSLSocket) "AUTHINFO USER" else if (offerStartTls) "STARTTLS" else null,
                ))
                "STARTTLS" -> if (!offerStartTls) out.line("502 no") else {
                    out.line("382 go on" + if (inject.isEmpty()) "" else "\r\n$inject")
                    s = tls(raw)
                    input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    out = s.getOutputStream()
                }
                "MODE" -> out.line("200 posting allowed")
                "LIST" -> when (arg.uppercase()) {
                    "", "ACTIVE" -> out.block("215 list follows", listOf("tilde.test ${articles.size} 1 y", "tilde.meta 0 1 n"))
                    "NEWSGROUPS" -> out.block("215 descriptions follow", listOf("tilde.test\tTesting ground", "tilde.meta\tAbout this server"))
                    else -> out.line("501 unknown list")
                }
                "GROUP" -> if (arg == "tilde.test") out.line("211 ${articles.size} 1 ${articles.size} tilde.test") else out.line("411 no such group")
                "OVER", "XOVER" -> {
                    val (lo, hi) = arg.split('-').map { it.toLong() }
                    val lines = (lo..hi).filter { it in 1..articles.size }.map { overviewLine(it) }
                    if (lines.isEmpty()) out.line("423 no articles in that range") else out.block("224 overview follows", lines)
                }
                "ARTICLE" -> {
                    val idx = arg.toIntOrNull()?.minus(1)
                        ?: articles.indexOfFirst { header(it, "Message-ID") == arg }
                    if (idx !in articles.indices) out.line("430 no such article")
                    else out.block("220 ${idx + 1} ${header(articles[idx], "Message-ID")}", articles[idx].split('\n'))
                }
                "AUTHINFO" -> {
                    val sub = arg.substringBefore(' ').uppercase()
                    val value = arg.substringAfter(' ', "")
                    if (sub == "USER") { pendingUser = value; out.line("381 password required") }
                    else if (sub == "PASS" && pendingUser == user && value == pass) { authed = true; out.line("281 authentication accepted") }
                    else out.line("481 authentication failed")
                }
                "POST" -> {
                    if (requireAuthForPost && !authed) { out.line("480 authentication required"); continue }
                    out.line("340 send article")
                    val lines = ArrayList<String>()
                    while (true) {
                        val l = input.readLine() ?: break
                        if (l == ".") break
                        lines += if (l.startsWith("..")) l.substring(1) else l
                    }
                    val article = lines.joinToString("\n")
                    if (dropAfterPost != null && !dropped) {
                        dropped = true
                        if (dropAfterPost) posted += article
                        return@use
                    }
                    if (posted.any { header(it, "Message-ID") == header(article, "Message-ID") }) {
                        out.line("441 435 Duplicate")
                        continue
                    }
                    posted += article
                    out.line("240 article received")
                }
                "STAT" -> out.line(if ((posted + articles).any { header(it, "Message-ID") == arg }) "223 0 $arg" else "430 no such article")
                "QUIT" -> { out.line("205 bye"); break }
                else -> out.line("500 what?")
            }
        }
    }

    private fun overviewLine(n: Long): String {
        val a = articles[(n - 1).toInt()]
        return listOf(
            n.toString(), header(a, "Subject"), header(a, "From"), header(a, "Date"),
            header(a, "Message-ID"), header(a, "References"), a.length.toString(), a.lines().size.toString(),
        ).joinToString("\t")
    }

    private fun header(article: String, name: String): String =
        article.substringBefore("\n\n").lines()
            .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
            ?.substringAfter(':')?.trim().orEmpty()

    private fun OutputStream.line(s: String) {
        write((s + "\r\n").toByteArray(Charsets.UTF_8)); flush()
    }

    private fun OutputStream.block(status: String, lines: List<String>) {
        val sb = StringBuilder(status).append("\r\n")
        for (l in lines) {
            if (l.startsWith(".")) sb.append('.')
            sb.append(l).append("\r\n")
        }
        sb.append(".\r\n")
        write(sb.toString().toByteArray(Charsets.UTF_8)); flush()
    }

    override fun close() = server.close()

    companion object {
        /** Un certificado recién hecho para «localhost», para no guardar una clave privada en el repo. */
        private val store: KeyStore by lazy {
            val dir = Files.createTempDirectory("otternews").toFile()
            val f = File(dir, "nntp.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool").path
            val p = ProcessBuilder(
                keytool, "-genkeypair", "-keyalg", "EC", "-alias", "nntp", "-dname", "CN=localhost",
                "-ext", "san=dns:localhost", "-storetype", "PKCS12", "-storepass", "prueba", "-keystore", f.path,
            ).redirectErrorStream(true).start()
            val said = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { said }
            KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "prueba".toCharArray()) } }
                .also { dir.deleteRecursively() }
        }

        private val context: SSLContext by lazy {
            val k = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "prueba".toCharArray()) }
            SSLContext.getInstance("TLS").apply { init(k.keyManagers, null, null) }
        }

        val fingerprint: String by lazy { Tls.fingerprint(store.getCertificate("nntp") as X509Certificate) }

        val trust by lazy {
            Tls.trustOf(KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setCertificateEntry("nntp", store.getCertificate("nntp"))
            })
        }
    }
}
