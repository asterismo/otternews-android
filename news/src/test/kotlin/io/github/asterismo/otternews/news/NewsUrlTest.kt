/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewsUrlTest {
    @Test
    fun enlaces() {
        fun check(url: String, host: String?, port: Int?, group: String?, id: String?, tls: Boolean = false) =
            assertEquals(url, NewsUrl(host, port, tls, group, id), NewsUrl.parse(url))
        check("news:tilde.club", null, null, "tilde.club", null)
        check("NEWS:a%2Fb+c@x.org", null, null, null, "<a/b+c@x.org>")
        check("news:<a@b>", null, null, null, "<a@b>")
        check("news://news.tilde.club/tilde.meta", "news.tilde.club", null, "tilde.meta", null)
        check("news://ana@h:1119/x@y", "h", 1119, null, "<x@y>")
        check("nntps://h/tilde.meta/123", "h", null, "tilde.meta", null, tls = true)
        check("nntp://h", "h", null, null, null)
        for (bad in listOf("news:", "news:*", "https://a.b/", "news:hola que tal", "news:a@b%0d%0aQUIT", "news:x%0ay")) assertNull(bad, NewsUrl.parse(bad))
    }
}
