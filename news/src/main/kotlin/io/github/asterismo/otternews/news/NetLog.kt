/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

/** Qué es cada línea del registro de conexiones. */
enum class LogKind { INFO, SEND, RECV, ERROR }

data class LogLine(
    val seq: Long,
    val time: Long,
    val kind: LogKind,
    /** Servidor, o el nombre de la prueba de conexión. */
    val who: String,
    /** "NNTP", "TLS" o "HTTP". */
    val proto: String,
    val text: String,
)

/**
 * Registro de conexiones: las últimas líneas que se intercambiaron con los servidores.
 *
 * Vive solo en memoria. Las credenciales se tapan antes de guardar la línea, y del contenido
 * de los mensajes queda solo el tamaño. Se puede usar desde cualquier hilo.
 */
class NetLog(
    private val maxLines: Int = MAX_LINES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lines = ArrayDeque<LogLine>()
    private var nextSeq = 1L

    fun info(who: String, proto: String, text: String) = add(LogKind.INFO, who, proto, clean(text))

    fun error(who: String, proto: String, text: String) = add(LogKind.ERROR, who, proto, clean(text))

    fun received(who: String, proto: String, text: String) = add(LogKind.RECV, who, proto, clean(text))

    /** Un comando nuestro. Si es de autenticación, se guarda sin la credencial. */
    fun sent(who: String, proto: String, command: String) =
        add(LogKind.SEND, who, proto, clean(maskCredentials(command)))

    /** Contenido de un mensaje: queda solo el tamaño. */
    fun content(kind: LogKind, who: String, proto: String, size: Long) =
        add(kind, who, proto, "[$size bytes]")

    /** Las líneas con seq mayor que [after], de la más vieja a la más nueva. */
    @Synchronized
    fun since(after: Long = 0): List<LogLine> = lines.filter { it.seq > after }

    @Synchronized
    fun clear() = lines.clear()

    @Synchronized
    private fun add(kind: LogKind, who: String, proto: String, text: String) {
        lines.addLast(LogLine(nextSeq++, clock(), kind, who, proto, text))
        while (lines.size > maxLines) lines.removeFirst()
    }

    companion object {
        const val MAX_LINES = 5000
        const val MASK = "********"
        private const val MAX_TEXT = 500

        /** «AUTHINFO USER ana» y «AUTHINFO PASS …»: queda el comando, no la credencial. */
        private val AUTH = Regex(
            """^\s*(AUTHINFO\s+\S+)\s.*""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        fun maskCredentials(command: String): String {
            val m = AUTH.find(command) ?: return command
            return m.groupValues[1] + " " + MASK
        }

        /** Una sola línea imprimible, con un largo razonable. */
        private fun clean(text: String): String {
            val first = text.lineSequence().firstOrNull().orEmpty()
            val printable = first.map { if (it == '\t' || !it.isISOControl()) it else '?' }.joinToString("")
            return if (printable.length > MAX_TEXT) printable.take(MAX_TEXT) + "…" else printable
        }
    }
}
