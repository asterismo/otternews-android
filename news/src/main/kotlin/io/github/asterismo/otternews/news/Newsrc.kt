/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

/**
 * Suscripciones y marcas de leído de un servidor, en el formato .newsrc de siempre:
 *
 *     comp.lang.c: 1-1520,1523
 *     tilde.projects! 1-40
 *
 * «:» es suscripto y «!» no. Se lee y se escribe igual que en el escritorio.
 * Se puede usar desde cualquier hilo.
 */
class Newsrc(text: String = "") {
    private class Entry(val name: String) {
        var subscribed = false
        val ranges = ArrayList<LongRange>()
    }

    private val entries = LinkedHashMap<String, Entry>()

    init {
        parse(text, merge = false)
    }

    /** En el orden del archivo. */
    @get:Synchronized
    val subscribed: List<String> get() = entries.values.filter { it.subscribed }.map { it.name }

    @Synchronized
    fun isSubscribed(group: String): Boolean = entries[group]?.subscribed == true

    @Synchronized
    fun setSubscribed(group: String, on: Boolean) {
        val e = entries[group] ?: if (on) Entry(group) else return
        if (e.subscribed == on) return
        e.subscribed = on
        if (on) { // al final de la lista
            entries.remove(group)
            entries[group] = e
        }
    }

    @Synchronized
    fun isRead(group: String, number: Long): Boolean = entries[group]?.let { contains(it.ranges, number) } == true

    /** Cuáles de estos números no están leídos. */
    @Synchronized
    fun unread(group: String, numbers: Iterable<Long>): List<Long> {
        val r = entries[group]?.ranges ?: return numbers.toList()
        return numbers.filter { !contains(r, it) }
    }

    @Synchronized
    fun mark(group: String, lo: Long, hi: Long = lo, read: Boolean = true) {
        val from = lo.coerceAtLeast(1)
        if (hi < from || !validName(group)) return
        val e = entries.getOrPut(group) { Entry(group) }
        if (read) add(e.ranges, from, hi) else remove(e.ranges, from, hi)
    }

    /** ¿Hay alguna marca para el grupo? Si no, nunca se abrió. */
    @Synchronized
    fun hasMarks(group: String): Boolean = entries[group]?.ranges?.isNotEmpty() == true

    @Synchronized
    fun forget(group: String) {
        entries.remove(group)
    }

    /** Suma otro .newsrc: une las suscripciones y las marcas. */
    fun merge(text: String) = parse(text, merge = true)

    @Synchronized
    override fun toString(): String = buildString {
        for (e in entries.values) {
            if (!e.subscribed && e.ranges.isEmpty()) continue
            append(e.name).append(if (e.subscribed) ':' else '!').append(' ')
            e.ranges.joinTo(this, ",") { if (it.first == it.last) it.first.toString() else "${it.first}-${it.last}" }
            append('\n')
        }
    }

    @Synchronized
    private fun parse(text: String, merge: Boolean) {
        for (line in text.lineSequence()) {
            if (line.isEmpty() || line[0] == '#') continue
            val sep = line.indexOfAny(charArrayOf(':', '!'))
            if (sep <= 0) continue
            val name = line.substring(0, sep).trim()
            if (!validName(name)) continue
            val e = entries.getOrPut(name) { Entry(name) }
            val on = line[sep] == ':'
            e.subscribed = if (merge) e.subscribed || on else on
            for (part in line.substring(sep + 1).split(',')) {
                val s = part.trim()
                val lo = s.substringBefore('-').trim().toLongOrNull() ?: continue
                val hi = if ('-' in s) s.substringAfter('-').trim().toLongOrNull() ?: continue else lo
                if (lo > 0 && hi >= lo) add(e.ranges, lo, hi)
            }
        }
    }

    private companion object {
        fun validName(s: String) = s.isNotEmpty() && s.none { it == ':' || it == '!' || it.isWhitespace() || it.isISOControl() }

        fun contains(r: List<LongRange>, n: Long): Boolean {
            var lo = 0
            var hi = r.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                when {
                    n < r[mid].first -> hi = mid
                    n > r[mid].last -> lo = mid + 1
                    else -> return true
                }
            }
            return false
        }

        /** Agrega lo..hi y junta los tramos que se tocan. */
        fun add(r: MutableList<LongRange>, lo: Long, hi: Long) {
            // Lo habitual: seguir el último tramo.
            val last = r.lastOrNull()
            if (last == null || lo - 1 > last.last) {
                r.add(lo..hi)
                return
            }
            var from = lo
            var to = hi
            val before = ArrayList<LongRange>()
            val after = ArrayList<LongRange>()
            for (c in r) {
                // Las restas van del lado que no puede desbordar: las marcas llegan hasta el máximo.
                when {
                    c.last < from - 1 -> before.add(c)
                    c.first - 1 > to -> after.add(c)
                    else -> {
                        from = minOf(from, c.first)
                        to = maxOf(to, c.last)
                    }
                }
            }
            r.clear()
            r.addAll(before)
            r.add(from..to)
            r.addAll(after)
        }

        fun remove(r: MutableList<LongRange>, lo: Long, hi: Long) {
            val out = ArrayList<LongRange>()
            for (c in r) {
                if (c.last < lo || c.first > hi) {
                    out.add(c)
                    continue
                }
                if (c.first < lo) out.add(c.first..lo - 1)
                if (c.last > hi) out.add(hi + 1..c.last)
            }
            r.clear()
            r.addAll(out)
        }
    }
}
