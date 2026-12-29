/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

/** Un pedazo de mensaje como se muestra. */
data class Block(
    val kind: BodySegments.Kind,
    /** Sin los «>» si es una cita. */
    val text: String,
    /** Nivel de la cita, desde 1. */
    val level: Int = 0,
    /** Los pedazos de una misma cita, que se pliegan juntos. */
    val group: Int = 0,
)

object Blocks {
    fun of(body: String): List<Block> = BodySegments.split(body).flatMapIndexed { i, seg ->
        if (seg.kind != BodySegments.Kind.QUOTE) return@flatMapIndexed listOf(Block(seg.kind, seg.text, group = i))
        val out = ArrayList<Block>()
        var level = 0
        val lines = ArrayList<String>()
        fun flush() {
            if (lines.isNotEmpty()) out += Block(seg.kind, lines.joinToString("\n"), level, i)
            lines.clear()
        }
        for (l in seg.lines) {
            val n = quoteLevel(l)
            if (n != level) flush()
            level = n
            lines += unquote(l, n)
        }
        flush()
        out
    }

    private fun unquote(line: String, level: Int): String {
        var left = level
        var i = 0
        while (i < line.length && left > 0) if (line[i++] == '>') left--
        return line.substring(i).removePrefix(" ")
    }
}

/** Las direcciones que se pueden tocar en un texto. */
object Links {
    class Link(val range: IntRange, val url: String)

    private val URL = Regex("""\b(?:https?://|nntps?://|news:|mailto:)[^\s<>"«»“”]+""", RegexOption.IGNORE_CASE)

    fun find(text: String): List<Link> = URL.findAll(text).mapNotNull { m ->
        var s = m.value
        // La puntuación del final es de la frase; un paréntesis, solo si no se abrió adentro.
        while (s.isNotEmpty()) {
            val c = s.last()
            if (c in ".,;:!?'*_" || (c == ')' && s.count { it == '(' } < s.count { it == ')' }) || (c == ']' && '[' !in s)) s = s.dropLast(1) else break
        }
        if (s.length <= s.indexOf(':') + 1 || s.endsWith("//")) null else Link(m.range.first until m.range.first + s.length, s)
    }.toList()
}
