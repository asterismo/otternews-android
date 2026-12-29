/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.File
import java.io.FileOutputStream

/**
 * Archivos de configuración en el formato GKeyFile de GLib, el que usa el escritorio.
 * Conserva el orden y las claves que no conoce.
 */
class KeyFile {
    private val groups = LinkedHashMap<String, LinkedHashMap<String, String>>()

    val groupNames: List<String> get() = groups.keys.toList()

    fun has(group: String, key: String): Boolean = groups[group]?.containsKey(key) == true

    fun keys(group: String): List<String> = groups[group]?.keys?.toList().orEmpty()

    fun string(group: String, key: String): String? = groups[group]?.get(key)?.let { unescape(it) }

    fun int(group: String, key: String): Int? = groups[group]?.get(key)?.trim()?.toIntOrNull()

    fun long(group: String, key: String): Long? = groups[group]?.get(key)?.trim()?.toLongOrNull()

    fun boolean(group: String, key: String): Boolean? = when (groups[group]?.get(key)?.trim()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    /** Una lista separada por «;», con «\;» para el punto y coma. */
    fun list(group: String, key: String): List<String> {
        val raw = groups[group]?.get(key) ?: return emptyList()
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < raw.length) {
            when {
                raw[i] == '\\' && raw.getOrNull(i + 1) == ';' -> {
                    cur.append(';')
                    i++
                }
                raw[i] == '\\' && i + 1 < raw.length -> cur.append(raw[i]).append(raw[++i])
                raw[i] == ';' -> {
                    out += unescape(cur.toString())
                    cur.clear()
                }
                else -> cur.append(raw[i])
            }
            i++
        }
        if (cur.isNotEmpty()) out += unescape(cur.toString())
        return out
    }

    fun set(group: String, key: String, value: String) = put(group, key, escape(value))

    fun set(group: String, key: String, value: Boolean) = put(group, key, value.toString())

    fun set(group: String, key: String, value: Number) = put(group, key, value.toString())

    fun set(group: String, key: String, values: List<String>) =
        put(group, key, values.joinToString("") { escape(it).replace(";", "\\;") + ";" })

    fun remove(group: String) {
        groups.remove(group)
    }

    fun remove(group: String, key: String) {
        groups[group]?.remove(key)
    }

    private fun put(group: String, key: String, raw: String) {
        require(group.isNotEmpty() && group.none { it == '[' || it == ']' || it.isISOControl() }) { "Bad group: $group" }
        groups.getOrPut(group) { LinkedHashMap() }[key] = raw
    }

    override fun toString(): String = groups.entries.joinToString("\n") { (g, kv) ->
        "[$g]\n" + kv.entries.joinToString("") { (k, v) -> "$k=$v\n" }
    }

    /** Escribe al lado y renombra: nunca queda un archivo a medias. */
    fun save(file: File, comment: String = "") {
        val head = comment.lines().filter { it.isNotEmpty() }.joinToString("") { "# $it\n" }
        writeAtomic(file, (if (head.isEmpty()) "" else head + "\n").toByteArray() + toString().toByteArray())
    }

    companion object {
        fun load(file: File): KeyFile = if (file.isFile) parse(file.readText()) else KeyFile()

        fun parse(text: String): KeyFile {
            val out = KeyFile()
            var group: LinkedHashMap<String, String>? = null
            for (line in text.lineSequence()) {
                val l = line.trimEnd('\r').trimStart()
                if (l.isEmpty() || l.startsWith("#")) continue
                if (l.startsWith("[")) {
                    val name = l.substring(1).substringBeforeLast(']')
                    group = out.groups.getOrPut(name) { LinkedHashMap() }
                    continue
                }
                val eq = l.indexOf('=')
                if (eq > 0) group?.put(l.substring(0, eq).trimEnd(), l.substring(eq + 1).trimStart())
            }
            return out
        }

        fun writeAtomic(file: File, data: ByteArray) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".nuevo")
            FileOutputStream(tmp).use {
                it.write(data)
                it.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw java.io.IOException("Could not write ${file.name}")
            }
        }

        private fun escape(s: String): String {
            val out = StringBuilder()
            var leading = true
            for (c in s) {
                when (c) {
                    ' ' -> out.append(if (leading) "\\s" else " ")
                    '\t' -> out.append(if (leading) "\\t" else "\t")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\\' -> out.append("\\\\")
                    else -> out.append(c)
                }
                if (c != ' ' && c != '\t') leading = false
            }
            return out.toString()
        }

        private fun unescape(s: String): String {
            if ('\\' !in s) return s
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                if (s[i] != '\\' || i + 1 >= s.length) {
                    out.append(s[i++])
                    continue
                }
                when (val c = s[i + 1]) {
                    's' -> out.append(' ')
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    '\\' -> out.append('\\')
                    else -> out.append('\\').append(c)
                }
                i += 2
            }
            return out.toString()
        }
    }
}
