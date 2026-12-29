/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

/** A node of the reply tree. [message] is null for articles we only know by reference. */
class ThreadNode(val id: String) {
    var message: Overview? = null
    var parent: ThreadNode? = null
    val children = mutableListOf<ThreadNode>()

    fun isAncestorOf(other: ThreadNode): Boolean {
        var p: ThreadNode? = other
        while (p != null) {
            if (p === this) return true
            p = p.parent
        }
        return false
    }

    fun firstDate(): Long = message?.date ?: children.minOfOrNull { it.firstDate() } ?: 0

    fun firstMessage(): Overview? =
        message ?: children.mapNotNull { it.firstMessage() }.minByOrNull { it.date }
}

/** A post placed in a topic: its depth in the tree and the post it answers. */
data class ThreadedPost(val overview: Overview, val depth: Int, val parent: Overview?)

/** A discussion as the forum view shows it. */
data class Topic(
    val rootId: String,
    val subject: String,
    val starter: Overview,
    /** Depth-first order, children by date: the tree view. */
    val tree: List<ThreadedPost>,
    val lastDate: Long,
) {
    val replyCount: Int get() = tree.size - 1
    val messageIds: List<String> get() = tree.map { it.overview.messageId }

    /** Chronological order: the flat forum view. */
    val chronological: List<ThreadedPost> get() = tree.sortedBy { it.overview.date }
}

/**
 * Builds topics from overview data with a simplified version of Jamie Zawinski's
 * threading algorithm (https://www.jwz.org/doc/threading.html): References first,
 * then subject matching for replies whose references were lost.
 */
object Threader {

    fun build(messages: List<Overview>): List<Topic> {
        val table = LinkedHashMap<String, ThreadNode>()
        fun node(id: String) = table.getOrPut(id) { ThreadNode(id) }

        fun link(parent: ThreadNode, child: ThreadNode) {
            if (child.parent != null || parent === child || child.isAncestorOf(parent)) return
            child.parent = parent
            parent.children += child
        }

        for (m in messages) {
            var id = m.messageId.ifBlank { "<missing-${m.number}@otternews>" }
            var n = node(id)
            if (n.message != null) { // duplicate Message-ID: keep both
                id = "<dup-${m.number}-$id>"
                n = node(id)
            }
            n.message = m

            var prev: ThreadNode? = null
            for (ref in m.references) {
                val r = node(ref)
                if (prev != null) link(prev, r)
                prev = r
            }
            // The article's own References decide its parent.
            val oldParent = n.parent
            if (oldParent != null && oldParent !== prev) {
                oldParent.children.remove(n)
                n.parent = null
            }
            if (prev != null) link(prev, n)
        }

        val roots = table.values.filter { it.parent == null }.toMutableList()
        prune(roots, isRoot = true)
        mergeBySubject(roots)

        return roots.mapNotNull { root -> toTopic(root) }.sortedByDescending { it.lastDate }
    }

    /** Remove placeholder nodes (articles we never saw), promoting their children. */
    private fun prune(list: MutableList<ThreadNode>, isRoot: Boolean) {
        var i = 0
        while (i < list.size) {
            val c = list[i]
            prune(c.children, isRoot = false)
            if (c.message == null && c.children.isEmpty()) {
                list.removeAt(i)
                continue
            }
            // Keep an empty root that holds several replies together; otherwise promote.
            if (c.message == null && (!isRoot || c.children.size == 1)) {
                val kids = c.children.toList()
                c.children.clear()
                kids.forEach { it.parent = c.parent }
                list.removeAt(i)
                list.addAll(i, kids)
                continue
            }
            i++
        }
    }

    /** Attach "Re: X" roots (lost references) under the root that started "X". */
    private fun mergeBySubject(roots: MutableList<ThreadNode>) {
        val bySubject = HashMap<String, ThreadNode>()
        val ordered = roots.sortedBy { it.firstDate() }
        for (r in ordered) {
            val subject = r.firstMessage()?.subject ?: continue
            val key = normalize(subject)
            if (key.isEmpty()) continue
            val existing = bySubject[key]
            if (existing == null) {
                bySubject[key] = r
            } else if (Replies.isReply(subject)) {
                r.parent = existing
                existing.children += r
                roots.remove(r)
            }
        }
    }

    private fun normalize(s: String): String =
        Replies.stripRe(s).lowercase().replace(Regex("\\s+"), " ").trim()

    private fun toTopic(root: ThreadNode): Topic? {
        val posts = ArrayList<ThreadedPost>()
        fun walk(n: ThreadNode, depth: Int, parent: Overview?) {
            val m = n.message
            val nextDepth: Int
            val nextParent: Overview?
            if (m != null) {
                posts += ThreadedPost(m, depth, parent)
                nextDepth = depth + 1
                nextParent = m
            } else {
                nextDepth = depth
                nextParent = parent
            }
            n.children.sortedBy { it.firstDate() }.forEach { walk(it, nextDepth, nextParent) }
        }
        walk(root, 0, null)
        if (posts.isEmpty()) return null
        val starter = posts.first().overview
        return Topic(
            rootId = root.id,
            subject = Replies.stripRe(starter.subject).ifEmpty { Words.current.noSubject },
            starter = starter,
            tree = posts,
            lastDate = posts.maxOf { it.overview.date },
        )
    }
}
