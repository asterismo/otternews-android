/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Lo justo del formato tar para los respaldos: archivos comunes y carpetas, con nombres largos. */
class TarWriter(private val out: OutputStream) {
    fun directory(path: String) = header(path.trimEnd('/') + "/", 0, '5', "0000700", System.currentTimeMillis())

    fun file(path: String, data: ByteArray, modified: Long = System.currentTimeMillis()) {
        header(path, data.size.toLong(), '0', "0000600", modified)
        out.write(data)
        pad(data.size.toLong())
    }

    /** Las dos marcas del final; no cierra [out]. */
    fun finish() = out.write(ByteArray(BLOCK * 2))

    private fun header(path: String, size: Long, type: Char, mode: String, modified: Long) {
        val name = path.toByteArray()
        if (name.size > 100) {
            // Extensión de GNU: el nombre va antes, como si fuera un archivo.
            block("././@LongLink".toByteArray(), name.size + 1L, 'L', "0000000", 0)
            out.write(name + 0)
            pad(name.size + 1L)
        }
        block(name.copyOf(minOf(name.size, 100)), size, type, mode, modified)
    }

    private fun block(name: ByteArray, size: Long, type: Char, mode: String, modified: Long) {
        val b = ByteArray(BLOCK)
        fun put(at: Int, s: String) = s.toByteArray().copyInto(b, at)
        name.copyInto(b)
        put(100, mode)
        put(108, "0000000")
        put(116, "0000000")
        put(124, size.toString(8).padStart(11, '0'))
        put(136, (modified / 1000).coerceAtLeast(0).toString(8).padStart(11, '0'))
        put(148, "        ")
        b[156] = type.code.toByte()
        put(257, "ustar  ")
        put(148, b.sumOf { it.toInt() and 0xff }.toString(8).padStart(6, '0') + "\u0000 ")
        out.write(b)
    }

    private fun pad(size: Long) {
        val rest = (size % BLOCK).toInt()
        if (rest > 0) out.write(ByteArray(BLOCK - rest))
    }

    internal companion object {
        const val BLOCK = 512
    }
}

class TarReader(private val input: InputStream) {
    class Entry(val path: String, val directory: Boolean, val size: Long, val modified: Long)

    class FormatException(message: String) : IOException(message)

    private var left = 0L
    private var padding = 0L

    /** La entrada que sigue, o null al final. Lo que no se leyó de la anterior se saltea. */
    fun next(): Entry? {
        var longName: String? = null
        while (true) {
            skip(left + padding)
            left = 0
            padding = 0
            val b = block() ?: return null
            if (b.all { it.toInt() == 0 }) return null
            check(b)
            val size = number(b, 124, 12)
            if (size < 0) throw FormatException("Bad size")
            left = size
            padding = (TarWriter.BLOCK - size % TarWriter.BLOCK) % TarWriter.BLOCK
            when (val type = b[156].toInt().toChar()) {
                'L' -> longName = String(meta(size)).trimEnd('\u0000')
                'x' -> longName = pax(meta(size)) ?: longName
                'g' -> Unit
                '0', '\u0000', '7', '5' -> {
                    val prefix = if (String(b, 257, 6) == "ustar\u0000") text(b, 345, 155) else ""
                    val name = longName ?: (if (prefix.isEmpty()) "" else "$prefix/") + text(b, 0, 100)
                    return Entry(name, type == '5' || name.endsWith("/"), size, number(b, 136, 12) * 1000)
                }
                // Enlaces y dispositivos: un respaldo nunca los trae.
                else -> throw FormatException("Unexpected entry type")
            }
        }
    }

    /** El contenido de la última entrada. */
    fun copyTo(out: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw EOFException()
            out.write(buffer, 0, n)
            left -= n
        }
    }

    private fun meta(size: Long): ByteArray {
        if (size > 64 * 1024) throw FormatException("Name too long")
        return java.io.ByteArrayOutputStream().also { copyTo(it) }.toByteArray()
    }

    /** «LARGO path=NOMBRE\n» entre los atributos extendidos. */
    private fun pax(data: ByteArray): String? {
        var at = 0
        var found: String? = null
        while (at < data.size) {
            val space = (at until data.size).firstOrNull { data[it] == ' '.code.toByte() } ?: break
            val length = String(data, at, space - at).toIntOrNull() ?: break
            if (length <= space - at + 1 || at + length > data.size) break
            val record = String(data, space + 1, at + length - space - 2)
            if (record.startsWith("path=")) found = record.drop(5)
            at += length
        }
        return found
    }

    private fun block(): ByteArray? {
        val b = ByteArray(TarWriter.BLOCK)
        var n = 0
        while (n < b.size) {
            val r = input.read(b, n, b.size - n)
            if (r < 0) return if (n == 0) null else throw EOFException()
            n += r
        }
        return b
    }

    private fun skip(count: Long) {
        var n = count
        val buffer = ByteArray(64 * 1024)
        while (n > 0) {
            val r = input.read(buffer, 0, minOf(n, buffer.size.toLong()).toInt())
            if (r < 0) throw EOFException()
            n -= r
        }
    }

    private fun check(b: ByteArray) {
        val sum = b.indices.sumOf { if (it in 148..155) 32 else b[it].toInt() and 0xff }
        if (number(b, 148, 8) != sum.toLong()) throw FormatException("Not a tar file")
    }

    private fun text(b: ByteArray, at: Int, size: Int): String {
        var end = at
        while (end < at + size && b[end].toInt() != 0) end++
        return String(b, at, end - at)
    }

    private fun number(b: ByteArray, at: Int, size: Int): Long {
        // GNU guarda en binario lo que no entra en octal.
        if (b[at].toInt() and 0x80 != 0) {
            var v = (b[at].toInt() and 0x7f).toLong()
            for (i in at + 1 until at + size) v = (v shl 8) or (b[i].toLong() and 0xff)
            return v
        }
        val t = text(b, at, size).trim()
        return if (t.isEmpty()) 0 else t.toLongOrNull(8) ?: throw FormatException("Not a tar file")
    }
}
