/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.nio.charset.Charset

/**
 * Un lector de XML que perdona: muchos canales traen entidades de HTML, etiquetas sin cerrar o un «&» suelto.
 * No conoce DTD ni entidades externas, así que un canal no puede leer archivos ni hacer crecer el texto.
 */
class Xml private constructor(
    /** Sin el prefijo. */
    val name: String,
    private val prefix: String,
    private val tag: String,
    private val parent: Xml?,
    private val source: String,
    private val from: Int,
) {
    private val content = ArrayList<Any>()
    private var to = source.length
    private val depth: Int = (parent?.depth ?: 0) + 1

    val children: List<Xml> get() = content.filterIsInstance<Xml>()

    /** El espacio de nombres, o "" si no tiene. */
    val namespace: String by lazy {
        val key = if (prefix.isEmpty()) "xmlns" else "xmlns:$prefix"
        var n: Xml? = this
        while (n != null && Html.attribute(n.tag, key) == null) n = n.parent
        n?.let { Html.attribute(it.tag, key) }.orEmpty()
    }

    fun attribute(name: String): String? = Html.attribute(tag, name)

    fun child(name: String, namespace: String? = null): Xml? =
        children.firstOrNull { it.name == name && (namespace == null || it.namespace == namespace) }

    /** Todo el texto que tiene adentro, sin espacios en las puntas; null si queda vacío. */
    val text: String? get() = StringBuilder().also { collect(it) }.trim().toString().ifEmpty { null }

    /** Lo de adentro tal cual, con sus etiquetas. */
    val inner: String get() = source.substring(from, to)

    /** La dirección contra la que se completan los enlaces (xml:base). */
    fun base(document: String?): String? {
        val outer = if (parent == null) document else parent.base(document)
        val own = attribute("xml:base") ?: return outer
        return if (outer == null) own else Html.absolute(outer, own)
    }

    private fun collect(out: StringBuilder) {
        for (c in content) if (c is Xml) c.collect(out) else out.append(c as String)
    }

    companion object {
        private const val MAX_DEPTH = 256
        private val DECLARED = Regex("""^\s*<\?xml[^>]*?encoding\s*=\s*["']([\w.:-]+)["']""")

        /** Los bytes en texto: manda la marca de orden, después la declaración y después lo que dijo el servidor. */
        fun decode(data: ByteArray, charset: String? = null): String {
            fun starts(vararg b: Int) = data.size >= b.size && b.indices.all { data[it] == b[it].toByte() }
            val cs = when {
                starts(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8
                starts(0xFE, 0xFF) || starts(0xFF, 0xFE) -> Charsets.UTF_16
                else -> {
                    val head = String(data, 0, minOf(data.size, 200), Charsets.ISO_8859_1)
                    val name = DECLARED.find(head)?.groupValues?.get(1) ?: charset
                    name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
                }
            }
            return String(data, cs).removePrefix("\uFEFF")
        }

        /** La raíz, o null si no hay ninguna etiqueta. */
        fun parse(s: String): Xml? {
            var root: Xml? = null
            var cur: Xml? = null
            var pos = 0
            while (pos < s.length) {
                val lt = s.indexOf('<', pos).let { if (it < 0) s.length else it }
                if (lt > pos) cur?.content?.add(Html.entities(s.substring(pos, lt)))
                if (lt >= s.length) break
                if (s.startsWith("<![CDATA[", lt)) {
                    val end = s.indexOf("]]>", lt + 9).let { if (it < 0) s.length else it }
                    cur?.content?.add(s.substring(lt + 9, end))
                    pos = minOf(end + 3, s.length)
                    continue
                }
                if (s.startsWith("<!--", lt)) {
                    pos = s.indexOf("-->", lt + 4).let { if (it < 0) s.length else it + 3 }
                    continue
                }
                val next = s.getOrElse(lt + 1) { ' ' }
                if (!next.isLetter() && next !in "_/!?") {
                    cur?.content?.add("<")
                    pos = lt + 1
                    continue
                }
                val end = Html.tagEnd(s, lt)
                if (end < 0) break
                pos = end + 1
                if (next == '!' || next == '?') continue
                val start = lt + if (next == '/') 2 else 1
                var stop = start
                while (stop < end && !s[stop].isWhitespace() && s[stop] != '/') stop++
                val qname = s.substring(start, stop)
                if (next == '/') {
                    // Cierra también lo que quedó abierto adentro; si no estaba abierta, no es nada.
                    var n = cur
                    while (n != null && n.qualified != qname) n = n.parent
                    if (n == null) continue
                    var open = cur
                    while (open !== n) {
                        open!!.to = lt
                        open = open.parent
                    }
                    n.to = lt
                    cur = n.parent
                    if (cur == null) break
                    continue
                }
                val empty = s[end - 1] == '/'
                val x = Xml(qname.substringAfter(':'), qname.substringBefore(':', ""), s.substring(stop, if (empty) maxOf(stop, end - 1) else end), cur, s, end + 1)
                if (root == null) root = x
                cur?.content?.add(x)
                if (empty) {
                    x.to = end + 1
                    if (cur == null) break
                } else if (x.depth < MAX_DEPTH) {
                    cur = x
                }
            }
            return root
        }

        fun escape(s: String): String =
            s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }

    private val qualified: String get() = if (prefix.isEmpty()) name else "$prefix:$name"
}
