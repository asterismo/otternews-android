/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NntpClientTest {

    private val articles = listOf(
        """
        From: Ana <ana@tilde.test>
        Newsgroups: tilde.test
        Subject: Hello tildeverse
        Date: Mon, 7 Dec 2026 10:00:00 +0000
        Message-ID: <1@tilde.test>

        First post!
        .hidden line that starts with a dot
        """.trimIndent(),
        """
        From: =?UTF-8?Q?Jos=C3=A9?= <jose@tilde.test>
        Newsgroups: tilde.test
        Subject: Re: Hello tildeverse
        Date: Mon, 7 Dec 2026 11:00:00 -0300
        Message-ID: <2@tilde.test>
        References: <1@tilde.test>
        Content-Type: text/plain; charset=UTF-8
        Content-Transfer-Encoding: quoted-printable

        Ana wrote:
        > First post!

        Bienvenida, a=C3=BAn hay caf=C3=A9.
        """.trimIndent(),
    )

    private lateinit var server: FakeNntpServer
    private lateinit var client: NntpClient

    @Before
    fun setUp() {
        server = FakeNntpServer(articles)
        client = NntpClient("localhost", server.port, Security.STARTTLS, timeoutMs = 5_000, trust = FakeNntpServer.trust)
        client.connect()
    }

    @After
    fun tearDown() {
        client.close()
        server.close()
    }

    @Test
    fun connectsAndReadsCapabilities() {
        assertTrue(client.postingAllowed)
        assertTrue("OVER" in client.capabilities)
    }

    @Test
    fun listsGroupsAndDescriptions() {
        val groups = client.listActive()
        assertEquals(listOf("tilde.test", "tilde.meta"), groups.map { it.name })
        assertTrue(groups[0].postingAllowed)
        assertEquals(false, groups[1].postingAllowed)
        assertEquals("Testing ground", client.listNewsgroups()["tilde.test"])
    }

    @Test
    fun fetchesOverviewAndThreads() {
        val g = client.group("tilde.test")
        assertEquals(2L, g.high)
        val ov = client.overview(g.low, g.high)
        assertEquals(2, ov.size)
        assertEquals("José", ov[1].author)
        assertEquals(listOf("<1@tilde.test>"), ov[1].references)

        val topics = Threader.build(ov)
        assertEquals(1, topics.size)
        assertEquals(1, topics[0].replyCount)
        assertEquals("Hello tildeverse", topics[0].subject)
    }

    @Test
    fun emptyRangeGivesNoOverview() {
        client.group("tilde.test")
        assertTrue(client.overview(50, 60).isEmpty())
    }

    @Test
    fun fetchesAndDecodesArticles() {
        client.group("tilde.test")
        val first = client.article("<1@tilde.test>")
        assertTrue(first.body.contains("\n.hidden line"))
        val reply = client.article("2")
        assertTrue(reply.body.endsWith("Bienvenida, aún hay café."))
        assertEquals("José", reply.author)
    }

    @Test
    fun postAuthenticatesWhenAskedAndDotStuffs() {
        client.credentials = "ana" to "secreto"
        val raw = PostBuilder.build(
            Identity("Ana", "ana@tilde.test"),
            listOf("tilde.test"),
            "Re: Hello tildeverse",
            "Thanks!\n.dot line",
            references = listOf("<1@tilde.test>", "<2@tilde.test>"),
        )
        client.post(raw)
        assertTrue(client.authenticated)
        assertEquals(1, server.posted.size)
        val posted = server.posted[0]
        assertTrue(posted.contains("Newsgroups: tilde.test"))
        assertTrue(posted.contains("\n.dot line"))
        assertTrue(server.commands.contains("AUTHINFO PASS secreto"))
    }
}
