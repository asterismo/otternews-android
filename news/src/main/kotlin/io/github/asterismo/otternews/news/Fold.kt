/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.text.Normalizer
import java.util.Locale

/** Buscar sin importar mayúsculas ni tildes: «camara» encuentra «Cámara». */
object Fold {
    fun fold(s: String): String = build(s, null)

    /** Dónde aparece [query] en [text], sin superponerse. Los rangos son del texto original. */
    fun find(text: String, query: String): List<IntRange> {
        val q = fold(query.trim())
        if (q.isEmpty() || text.isEmpty()) return emptyList()
        val origin = ArrayList<Int>(text.length)
        val folded = build(text, origin)
        val out = ArrayList<IntRange>()
        var i = folded.indexOf(q)
        while (i >= 0) {
            val end = i + q.length
            // Hasta el carácter siguiente, así las tildes sueltas quedan adentro.
            val stop = if (end < origin.size) maxOf(origin[end], origin[end - 1] + 1) else text.length
            out += origin[i] until stop
            i = folded.indexOf(q, end)
        }
        return out
    }

    private fun build(s: String, origin: MutableList<Int>?): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            if (cp < 0x80) {
                out.append(if (cp in 0x41..0x5A) (cp + 32).toChar() else cp.toChar())
                origin?.add(i)
            } else {
                val piece = Normalizer.normalize(s.substring(i, i + n), Normalizer.Form.NFD).lowercase(Locale.ROOT)
                var k = 0
                while (k < piece.length) {
                    val c = piece.codePointAt(k)
                    val m = Character.charCount(c)
                    if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) {
                        if (c == 0xDF) out.append("ss") else out.appendCodePoint(c)
                        while (origin != null && origin.size < out.length) origin.add(i)
                    }
                    k += m
                }
            }
            i += n
        }
        return out.toString()
    }
}
