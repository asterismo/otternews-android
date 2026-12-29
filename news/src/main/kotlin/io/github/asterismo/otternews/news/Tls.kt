/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Cómo se cifra la conexión. No hay opción sin cifrar, a propósito. */
enum class Security { TLS, STARTTLS }

/** Por qué no se confía en un certificado. */
enum class CertProblem { UNTRUSTED, WRONG_NAME, EXPIRED, NOT_YET_VALID }

/** El certificado no es confiable y el usuario no lo aceptó. Todavía no se mandó ningún dato. */
class UntrustedCertificateException(
    val host: String,
    /** SHA-256 del certificado, en hexadecimal y minúsculas, como la guarda el escritorio. */
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val problems: Set<CertProblem>,
) : IOException("Untrusted certificate for $host: $problems")

object Tls {
    /** Las autoridades del sistema. */
    fun systemTrust(): X509TrustManager = trustOf(null)

    fun trustOf(store: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(store) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()

    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

    fun open(host: String, port: Int, timeoutMs: Int): Socket {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
        } catch (e: Exception) {
            s.close()
            throw e
        }
        return s
    }

    /**
     * Negocia TLS sobre [raw] y verifica la autoridad, las fechas y el nombre del servidor.
     * Si algo falla, solo se sigue cuando la huella es [accepted], la que aceptó el usuario.
     */
    fun wrap(raw: Socket, host: String, accepted: String? = null, trust: X509TrustManager = systemTrust()): SSLSocket {
        val check = Check(host, accepted, trust)
        // Un contexto por conexión: así no se retoma una sesión vieja sin volver a verificar.
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(check), null) }
        val s = context.socketFactory.createSocket(raw, host, raw.port, true) as SSLSocket
        try {
            s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            s.startHandshake()
        } catch (e: Exception) {
            s.close()
            throw check.rejected ?: e
        }
        if (!check.passed) {
            s.close()
            throw IOException("The server certificate was not checked")
        }
        return s
    }

    private class Check(
        private val host: String,
        private val accepted: String?,
        private val trust: X509TrustManager,
    ) : X509TrustManager {
        var rejected: UntrustedCertificateException? = null
        var passed = false

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain[0]
            val problems = LinkedHashSet<CertProblem>()
            try {
                trust.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                when (generateSequence<Throwable>(e) { it.cause }.take(10)
                    .firstOrNull { it is CertificateExpiredException || it is CertificateNotYetValidException }) {
                    is CertificateExpiredException -> problems += CertProblem.EXPIRED
                    is CertificateNotYetValidException -> problems += CertProblem.NOT_YET_VALID
                    else -> problems += CertProblem.UNTRUSTED
                }
            }
            if (!matches(leaf, host)) problems += CertProblem.WRONG_NAME
            val print = fingerprint(leaf)
            if (problems.isNotEmpty() && !print.equals(accepted?.replace(":", ""), ignoreCase = true)) {
                rejected = UntrustedCertificateException(
                    host, print, leaf.subjectX500Principal.name, leaf.issuerX500Principal.name, problems,
                )
                throw CertificateException(rejected)
            }
            passed = true
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("Not a server")

        override fun getAcceptedIssuers(): Array<X509Certificate> = trust.acceptedIssuers
    }

    /** RFC 6125: vale solo subjectAltName, y el comodín reemplaza únicamente la primera etiqueta entera. */
    fun matches(cert: X509Certificate, host: String): Boolean {
        val names = runCatching { cert.subjectAlternativeNames }.getOrNull().orEmpty()
        if (isIp(host)) {
            val want = InetAddress.getByName(host.trim('[', ']'))
            return names.any { it[0] == SAN_IP && runCatching { InetAddress.getByName(it[1] as String) }.getOrNull() == want }
        }
        return names.any { it[0] == SAN_DNS && nameMatches(it[1] as String, host) }
    }

    fun nameMatches(pattern: String, host: String): Boolean {
        val p = pattern.lowercase().trimEnd('.')
        val h = host.lowercase().trimEnd('.')
        if (p.isEmpty() || h.isEmpty()) return false
        if ('*' !in p) return p == h
        val rest = p.removePrefix("*.")
        if (!p.startsWith("*.") || '*' in rest || '.' !in rest) return false
        return h.indexOf('.') > 0 && h.substringAfter('.') == rest
    }

    private fun isIp(host: String) = ':' in host || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)

    private const val SAN_DNS = 2
    private const val SAN_IP = 7
}
