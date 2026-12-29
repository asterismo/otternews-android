/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/** Los dos respaldos, de ida y de vuelta. Con RESPALDO, contra el código del escritorio (.github/scripts/respaldo.sh). */
class BackupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = "una clave con ñandúes"

    private val server = ServerConf(
        "Club; ñ", "news.tilde.club", 119, Security.STARTTLS, "ana", " clave\\n=; ", "AB:CD", "Ana Ñandú", "ana@tilde.club", "Tilde", "ana\n  ~tilde",
        "tilde.club: 1-7\n", listOf("tilde.club"),
    )
    private val feed = FeedConf("Cielo & más", "https://cielo.test/rss?a=1", "https://cielo.test/", false, "\"v1\"", "ayer")
    private val prefs = KeyFile.parse("[vista]\nmodo=1\n[red]\narticulos_iniciales=1234\nactualizar_minutos=7\n[redactar]\najustar_lineas=0\n")

    private val cache = object : CacheSource {
        override fun groupList(server: String) = if (server == "servidor-1") listOf(GroupInfo("tilde.club", 7, 8, "m", "El club")) else emptyList()
        override fun groups(server: String) = if (server == "servidor-1") listOf("tilde.club") else listOf("canal-1")
        override fun overviews(server: String, group: String) =
            if (server == "servidor-1") listOf(Overview(7, "Hola\tñ", "José <j@b>", 1796648400000, "<a@b>", listOf("<x@y>"), 10, 2), Overview(8, "Re", "b", 0, "<c@d>", emptyList(), 0, 0))
            else listOf(Overview(1, "Nebulosa", "Cielo", 1796648400000, "<e1@canal.otternews>", emptyList(), 5, 1))
        override fun article(server: String, messageId: String) =
            if (messageId == "<c@d>") null else SavedArticle("Message-ID: $messageId\n\ncuerpo ñ\n".toByteArray(), 1796648400000)
        override fun guids(feed: String) = mapOf("nebulosa ñ" to 1L)
    }

    private fun full() = FullBackup(mapOf("servidor-1" to server), mapOf("canal-1" to feed), "canal-1! 1\n", prefs)
    private fun written() = ByteArrayOutputStream().also { full().write(it, key, "0.1", "2026-12-29 20:00", "teléfono", cache) }.toByteArray()

    @Test
    fun texto() {
        val t = ConfigText.write("0.1", "hoy", listOf(server), listOf(feed), prefs)
        assertTrue("clave" !in t)
        val c = ConfigText.read(t)!!
        assertEquals(listOf(server.copy(password = "")), c.servers)
        assertEquals(listOf(feed.copy(etag = "", lastModified = "")), c.feeds)
        assertEquals(prefs.toString(), KeyFile().also { c.copyPrefs(it) }.toString())
        assertNull(ConfigText.read("[grupo]\nclave=1\n"))
    }

    @Test
    fun todo() {
        val data = written()
        assertTrue(FullBackup.looksEncrypted(data))
        assertTrue("clave" !in String(data, Charsets.ISO_8859_1))
        val o = FullBackup.open(ByteArrayInputStream(data), tmp.newFolder(), key)
        assertEquals("teléfono", o.host)
        assertEquals(mapOf("servidor-1" to server), o.backup.servers)
        assertEquals(mapOf("canal-1" to feed), o.backup.feeds)
        assertEquals("canal-1! 1\n", o.backup.feedsNewsrc)
        assertEquals(cache.groupList("servidor-1"), o.groupList("servidor-1"))
        assertEquals(listOf("tilde.club"), o.groups("servidor-1"))
        assertEquals(cache.overviews("servidor-1", "tilde.club").map { it.copy(subject = it.subject.replace('\t', ' ')) }, o.overviews("servidor-1", "tilde.club"))
        assertEquals("Message-ID: <a@b>\n\ncuerpo ñ\n", String(o.article("servidor-1", "<a@b>")!!.raw))
        assertEquals(1796648400000, o.article("servidor-1", "<a@b>")!!.used)
        assertNull(o.article("servidor-1", "<c@d>"))
        assertEquals(cache.guids("canal-1"), o.guids("canal-1"))
    }

    @Test
    fun loQueNoSirve() {
        val data = written()
        fun fails(b: ByteArray, pass: String = key) = FullBackup.open(ByteArrayInputStream(b), tmp.newFolder(), pass)
        assertThrows(BackupPassphraseException::class.java) { fails(data, "otra") }
        assertThrows(BackupPassphraseException::class.java) { fails(data.copyOf(data.size - 30)) }
        for (i in listOf(data.size / 2, data.size - 10)) {
            assertThrows(BackupPassphraseException::class.java) { fails(data.clone().also { it[i] = (it[i] + 1).toByte() }) }
        }
        assertThrows(BackupPassphraseException::class.java) { fails("hola".toByteArray()) }
        // Un archivo que quiere escribir afuera de la carpeta.
        val bad = ByteArrayOutputStream()
        Symmetric.encrypt(bad, key).use { c ->
            java.util.zip.GZIPOutputStream(c).use { gz -> TarWriter(gz).apply { file("config/../../mal", ByteArray(1)); finish() } }
        }
        assertThrows(NotBackupException::class.java) { fails(bad.toByteArray()) }
    }

    @Test
    fun nombresDeGrupos() {
        assertEquals("a%2Fb%20c%2B%C3%B1-._~", FullBackup.escape("a/b c+ñ-._~"))
        assertEquals("articulos/", FullBackup.articlePath("<a@b>").take(10))
    }

    private fun desktop(vararg args: String): String {
        val bin = System.getenv("RESPALDO")
        assumeTrue("Sin el programa del escritorio", !bin.isNullOrEmpty())
        val p = ProcessBuilder(bin, *args).redirectErrorStream(true).start()
        val said = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(said, 0, p.exitValue())
        return said
    }

    @Test
    fun abreLosDelEscritorio() {
        val dir = tmp.newFolder()
        desktop("crear", dir.path)
        val c = ConfigText.read(File(dir, "escritorio.conf").readText())!!
        val want = ServerConf(
            "El club; con #cosas", "news.tilde.club", 119, Security.STARTTLS, "ana", " secreto\\n=;ñ ", "AB:CD", "Ana Ñandú", "ana@tilde.club", "Tilde",
            "ana\n  ~tilde", "tilde.club: 1-7\n", listOf("tilde.club"),
        )
        assertEquals(listOf(want, ServerConf("viejo.test", "viejo.test", 119, null)), c.servers)
        assertEquals(FeedConf("Cielo austral", "https://cielo.test/rss?a=1", "https://cielo.test/"), c.feeds.single())
        assertEquals(1234, KeyFile().also { c.copyPrefs(it) }.int("red", "articulos_iniciales"))

        val o = FullBackup.open(File(dir, "escritorio.gpg").inputStream(), tmp.newFolder(), key)
        assertEquals(want, o.backup.servers["servidor-1"])
        assertEquals(FeedConf("Cielo austral", "https://cielo.test/rss?a=1", "https://cielo.test/", true, "\"v1\"", "ayer"), o.backup.feeds["canal-1"])
        assertEquals("canal-1! 1\n", o.backup.feedsNewsrc)
        assertEquals(7, o.backup.prefs.int("red", "actualizar_minutos"))
        assertEquals(listOf(GroupInfo("tilde.club", 1, 8, "m", "El grupo del club")), o.groupList("servidor-1"))
        assertEquals(listOf("Hola ñ" to "Ana <ana@tilde.club>", "Otro" to "José <j@b>"), o.overviews("servidor-1", "tilde.club").map { it.subject to it.from })
        assertEquals("cuerpo", ArticleParser.parse(o.article("servidor-1", "<a@b>")!!.raw).body)
        assertEquals("Entrada", ArticleParser.parse(o.article(FullBackup.FEEDS, "<e1@canal.otternews>")!!.raw).body)
        assertEquals(mapOf("nebulosa ñ" to 1L), o.guids("canal-1"))
    }

    @Test
    fun elEscritorioAbreLosDeAndroid() {
        val dir = tmp.newFolder()
        File(dir, "android.conf").writeText(ConfigText.write("0.1", "hoy", listOf(server), listOf(feed), prefs))
        File(dir, "android.gpg").writeBytes(written())
        fun who(pass: String) = "servidor-1|Club; ñ|news.tilde.club|119|1|ana|$pass|AB:CD|Ana Ñandú|ana@tilde.club|Tilde|ana\\n  ~tilde|1\nnewsrc tilde.club: 1-7\n"
        val conf = desktop("sumar", dir.path)
        assertTrue(conf, conf.startsWith("agregados 2, al día 0\n" + who("-")))
        assertTrue(conf, "canal-1|Cielo & más|https://cielo.test/rss?a=1|https://cielo.test/|0|0|" in conf)
        assertTrue(conf, conf.endsWith("prefs 1 1234 7 0\n"))
        assertEquals(
            who(" clave\\n=; ") +
                "7|Hola ñ|José <j@b>|1796648400|<a@b>|cuerpo ñ\n\n8|Re|b|0|<c@d>|-\n" +
                "grupo tilde.club|m|El club\n" +
                "canal-1|Cielo & más|https://cielo.test/rss?a=1|https://cielo.test/|0|1|1\tnebulosa ñ\n" +
                "rss canal-1! 1\n\nprefs 1 1234 7 0\n",
            desktop("abrir", dir.path),
        )
    }
}
