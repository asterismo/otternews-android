/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.util.Date
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** El archivo no es un respaldo de OtterNews. */
class NotBackupException(cause: Throwable? = null) : IOException("Not an OtterNews backup", cause)

/** La contraseña no es esa, o el archivo está dañado: no hay forma de distinguirlo. */
class BackupPassphraseException(cause: Throwable? = null) : IOException("Wrong password or damaged file", cause)

/** Un servidor, como va en los archivos del escritorio. */
data class ServerConf(
    val name: String,
    val host: String,
    val port: Int,
    /** null es «ninguna»: sin cifrar. */
    val security: Security?,
    val username: String = "",
    val password: String = "",
    val acceptedCert: String? = null,
    val fromName: String = "",
    val email: String = "",
    val organization: String = "",
    val signature: String = "",
    val newsrc: String = "",
    /** Los grupos que se bajan enteros. */
    val whole: List<String> = emptyList(),
) {
    /** El mismo servidor y el mismo usuario, aunque tenga otro nombre. */
    fun same(o: ServerConf) = host.equals(o.host, ignoreCase = true) && port == o.port && username == o.username

    internal fun write(kf: KeyFile, g: String) {
        kf.set(g, "nombre", name)
        kf.set(g, "servidor", host)
        kf.set(g, "puerto", port)
        kf.set(g, "seguridad", when (security) { Security.TLS -> "tls"; Security.STARTTLS -> "starttls"; null -> "ninguna" })
        kf.set(g, "usuario", username)
        kf.set(g, "recordar_contrasena", true)
        if (!acceptedCert.isNullOrEmpty()) kf.set(g, "certificado_aceptado", acceptedCert)
        kf.set(g, "nombre_remitente", fromName)
        kf.set(g, "correo", email)
        kf.set(g, "organizacion", organization)
        kf.set(g, "firma", signature)
    }

    internal companion object {
        fun read(kf: KeyFile, g: String): ServerConf? {
            fun s(k: String) = kf.string(g, k).orEmpty()
            if (s("servidor").isBlank()) return null
            val security = when (s("seguridad")) { "ninguna" -> null; "starttls" -> Security.STARTTLS; else -> Security.TLS }
            val port = (kf.int(g, "puerto") ?: 0).takeIf { it in 1..65535 } ?: if (security == Security.TLS) 563 else 119
            return ServerConf(
                s("nombre").ifBlank { s("servidor") }, s("servidor").trim(), port, security, s("usuario"), s("contrasena"),
                s("certificado_aceptado").ifEmpty { null }, s("nombre_remitente"), s("correo"), s("organizacion"), s("firma"),
            )
        }
    }
}

data class FeedConf(
    val title: String,
    val url: String,
    val site: String = "",
    val titleAuto: Boolean = true,
    val etag: String = "",
    val lastModified: String = "",
) {
    internal fun write(kf: KeyFile, g: String) {
        kf.set(g, "titulo", title)
        kf.set(g, "direccion", url)
        kf.set(g, "sitio", site)
        kf.set(g, "titulo_automatico", titleAuto)
    }

    internal companion object {
        fun read(kf: KeyFile, g: String): FeedConf? {
            val url = kf.string(g, "direccion").orEmpty().trim()
            if (runCatching { Http.normalize(url) }.isFailure) return null
            return FeedConf(kf.string(g, "titulo").orEmpty().ifBlank { url }, url, kf.string(g, "sitio").orEmpty(), kf.boolean(g, "titulo_automatico") ?: true)
        }
    }
}

/** «Exportar configuración» del escritorio: un archivo de texto, que al importarlo se suma a lo que hay. */
class ConfigText(val date: String, val servers: List<ServerConf>, val feeds: List<FeedConf>, private val source: KeyFile) {
    val passwords: Boolean get() = servers.any { it.password.isNotEmpty() }

    /** Copia las preferencias en [to], con los nombres de otternews.conf. */
    fun copyPrefs(to: KeyFile) = copy(source, PREF, to, "")

    companion object {
        private const val PREF = "pref-"
        private const val NEWSRC = "newsrc:"

        private fun copy(from: KeyFile, cut: String, to: KeyFile, add: String) {
            for (g in from.groupNames) if (g.startsWith(cut)) for (k in from.keys(g)) from.string(g, k)?.let { to.set(add + g.removePrefix(cut), k, it) }
        }

        /** Nunca lleva las contraseñas: va sin cifrar. */
        fun write(version: String, date: String, servers: List<ServerConf>, feeds: List<FeedConf>, prefs: KeyFile): String {
            val kf = KeyFile()
            kf.set("otternews", "version", version)
            kf.set("otternews", "fecha", date)
            kf.set("otternews", "contrasenas", false)
            servers.forEachIndexed { i, s ->
                val id = "servidor-${i + 1}"
                s.write(kf, id)
                kf.set("$NEWSRC$id", "contenido", s.newsrc)
                if (s.whole.isNotEmpty()) kf.set("$NEWSRC$id", "completos", s.whole)
            }
            // Sin las marcas de los canales: los números de las entradas son de esta copia.
            feeds.forEachIndexed { i, f -> f.write(kf, "canal-${i + 1}") }
            copy(prefs, "", kf, PREF)
            return "# OtterNews\n\n$kf"
        }

        /** null si no es un respaldo. */
        fun read(text: String): ConfigText? {
            val kf = KeyFile.parse(text)
            if ("otternews" !in kf.groupNames) return null
            val servers = kf.groupNames.filter { it.startsWith("servidor-") }.mapNotNull { g ->
                ServerConf.read(kf, g)?.copy(newsrc = kf.string("$NEWSRC$g", "contenido").orEmpty(), whole = kf.list("$NEWSRC$g", "completos"))
            }
            return ConfigText(kf.string("otternews", "fecha").orEmpty(), servers, kf.groupNames.filter { it.startsWith("canal-") }.mapNotNull { FeedConf.read(kf, it) }, kf)
        }
    }
}

/** Una línea de la lista de grupos. */
data class GroupInfo(val name: String, val low: Long, val high: Long, val status: String, val description: String)

/** Un mensaje guardado, con la última vez que se abrió. */
class SavedArticle(val raw: ByteArray, val used: Long)

/** De dónde sale lo que ya está bajado. [server] es «servidor-1», o [FullBackup.FEEDS] para los canales. */
interface CacheSource {
    fun groupList(server: String): List<GroupInfo>

    /** Los grupos que tienen encabezados. */
    fun groups(server: String): List<String>
    fun overviews(server: String, group: String): List<Overview>
    fun article(server: String, messageId: String): SavedArticle?
    fun guids(feed: String): Map<String, Long>
}

/** «Exportar todo» del escritorio (migrate.c): un .tar.gz cifrado con contraseña, que reemplaza lo que hay. */
class FullBackup(
    /** «servidor-1» y así. */
    val servers: Map<String, ServerConf>,
    /** «canal-1» y así. */
    val feeds: Map<String, FeedConf>,
    val feedsNewsrc: String,
    /** otternews.conf. */
    val prefs: KeyFile,
) {
    fun write(out: OutputStream, passphrase: String, version: String, date: String, host: String, cache: CacheSource?, progress: (Int) -> Unit = {}) {
        Symmetric.encrypt(out, passphrase).use { cipher ->
            GZIPOutputStream(BufferedOutputStream(cipher, BUFFER), BUFFER).use { gz ->
                val tar = TarWriter(gz)
                tar.file(INFO, "# OtterNews\n[otternews]\nversion=$version\nfecha=$date\nequipo=$host\ncache=${cache != null}\n".toByteArray())
                tar.directory("config")
                for ((name, text) in config()) tar.file("config/$name", text.toByteArray())
                if (cache != null) {
                    tar.directory("cache")
                    var count = 0
                    for (id in servers.keys + FEEDS) {
                        val list = cache.groupList(id)
                        if (list.isNotEmpty()) tar.file("cache/$id/grupos.lista", list.joinToString("") { "${it.name}\t${it.low}\t${it.high}\t${it.status}\t${one(it.description)}\n" }.toByteArray())
                        for (g in cache.groups(id)) {
                            val dir = "cache/$id/grupos/${escape(g)}"
                            val over = cache.overviews(id, g).sortedBy { it.number }
                            if (over.isEmpty()) continue
                            tar.file("$dir/over", over.joinToString("") { line(it) }.toByteArray())
                            tar.file("$dir/rango", "${over.first().number} ${over.last().number}\n".toByteArray())
                            if (id == FEEDS) {
                                tar.file("$dir/guids", cache.guids(g).entries.sortedBy { it.value }.joinToString("") { "${it.value}\t${one(it.key)}\n" }.toByteArray())
                                val http = KeyFile().apply {
                                    set("http", "etag", feeds[g]?.etag.orEmpty())
                                    set("http", "last_modified", feeds[g]?.lastModified.orEmpty())
                                }
                                tar.file("$dir/http", http.toString().toByteArray())
                            }
                            for (o in over) {
                                val a = cache.article(id, o.messageId) ?: continue
                                tar.file("cache/$id/${articlePath(o.messageId)}", a.raw, a.used)
                                progress(++count)
                            }
                        }
                    }
                }
                tar.finish()
            }
        }
    }

    private fun config(): Map<String, String> {
        val conf = KeyFile()
        val pass = KeyFile()
        val whole = KeyFile()
        val rss = KeyFile()
        for ((id, s) in servers) {
            s.write(conf, id)
            if (s.password.isNotEmpty()) pass.set(id, "contrasena", s.password)
            if (s.whole.isNotEmpty()) whole.set(id, "grupos", s.whole)
        }
        for ((id, f) in feeds) f.write(rss, id)
        return mapOf(
            "servers.conf" to conf.toString(), "passwords" to pass.toString(), "completos.conf" to whole.toString(),
            "feeds.conf" to rss.toString(), "newsrc-$FEEDS" to feedsNewsrc, "otternews.conf" to prefs.toString(),
        ) + servers.map { (id, s) -> "newsrc-$id" to s.newsrc }
    }

    /** Un respaldo abierto en una carpeta. */
    class Opened(private val dir: File) : CacheSource {
        private val info = KeyFile.load(File(dir, INFO))
        val date: String get() = info.string("otternews", "fecha").orEmpty()
        val host: String get() = info.string("otternews", "equipo").orEmpty()
        val backup: FullBackup

        init {
            fun conf(name: String) = KeyFile.load(File(dir, "config/$name"))
            fun text(name: String) = File(dir, "config/$name").let { if (it.isFile) it.readText() else "" }
            val servers = conf("servers.conf")
            val pass = conf("passwords")
            val whole = conf("completos.conf")
            val rss = conf("feeds.conf")
            backup = FullBackup(
                servers.groupNames.filter { SERVER.matches(it) }.mapNotNull { id ->
                    ServerConf.read(servers, id)?.let {
                        id to it.copy(password = pass.string(id, "contrasena").orEmpty(), newsrc = text("newsrc-$id"), whole = whole.list(id, "grupos"))
                    }
                }.toMap(),
                rss.groupNames.filter { FEED.matches(it) }.mapNotNull { id ->
                    val http = KeyFile.load(File(dir, "cache/$FEEDS/grupos/$id/http"))
                    FeedConf.read(rss, id)?.let { id to it.copy(etag = http.string("http", "etag").orEmpty(), lastModified = http.string("http", "last_modified").orEmpty()) }
                }.toMap(),
                text("newsrc-$FEEDS"), conf("otternews.conf"),
            )
        }

        override fun groupList(server: String): List<GroupInfo> = lines("$server/grupos.lista").mapNotNull { l ->
            val f = l.split('\t', limit = 5)
            if (f.size < 4) null else GroupInfo(f[0], f[1].toLongOrNull() ?: 0, f[2].toLongOrNull() ?: 0, f[3].ifEmpty { "y" }, f.getOrElse(4) { "" })
        }

        override fun groups(server: String): List<String> =
            File(dir, "cache/$server/grupos").listFiles().orEmpty().filter { File(it, "over").isFile }.map { URLDecoder.decode(it.name.replace("+", "%2B"), "UTF-8") }.sorted()

        override fun overviews(server: String, group: String): List<Overview> =
            lines("$server/grupos/${escape(group)}/over").mapNotNull { OverviewParser.parse(it.toByteArray(Charsets.ISO_8859_1)) }.distinctBy { it.number }

        override fun article(server: String, messageId: String): SavedArticle? =
            File(dir, "cache/$server/${articlePath(messageId)}").takeIf { it.isFile }?.let { SavedArticle(it.readBytes(), it.lastModified()) }

        override fun guids(feed: String): Map<String, Long> = lines("$FEEDS/grupos/${escape(feed)}/guids", Charsets.UTF_8).mapNotNull { l ->
            val n = l.substringBefore('\t').toLongOrNull()
            if (n == null || '\t' !in l) null else l.substringAfter('\t') to n
        }.toMap()

        /** Los encabezados pueden traer cualquier codificación: se leen como bytes. */
        private fun lines(path: String, charset: java.nio.charset.Charset = if (path.endsWith("/over")) Charsets.ISO_8859_1 else Charsets.UTF_8): List<String> {
            val f = File(dir, "cache/$path")
            return if (f.isFile) f.readText(charset).split('\n').dropLast(1) else emptyList()
        }
    }

    companion object {
        /** El «servidor» de los canales. */
        const val FEEDS = "rss"
        private const val INFO = "otternews-todo.txt"
        private const val BUFFER = 1 shl 16

        /** Un mensaje más grande no entra en la base de datos; se puede volver a bajar. */
        private const val MAX_FILE = 1_000_000L
        private val SERVER = Regex("servidor-\\d{1,9}")
        private val FEED = Regex("canal-\\d{1,9}")
        private val CONFIG = Regex("config/(servers\\.conf|passwords|completos\\.conf|feeds\\.conf|otternews\\.conf|newsrc-(rss|servidor-\\d{1,9}))|otternews-todo\\.txt")
        private val LISTS = Regex("cache/(rss|servidor-\\d{1,9})/(grupos\\.lista|grupos/[^/]+/(over|guids|http))")
        private val ARTICLES = Regex("cache/(rss|servidor-\\d{1,9})/articulos/[0-9a-f]{2}/[0-9a-f]{40}")

        fun articlePath(messageId: String): String = FeedParser.sha1(messageId).let { "articulos/${it.take(2)}/$it" }

        /** Como g_uri_escape_string: todo menos letras, números y «-._~». */
        fun escape(s: String): String = buildString {
            for (b in s.toByteArray()) {
                val c = (b.toInt() and 0xff).toChar()
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~") append(c) else append("%%%02X".format(c.code))
            }
        }

        private fun one(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

        private fun line(o: Overview) =
            "${o.number}\t${one(o.subject)}\t${one(o.from)}\t${if (o.date > 0) Dates.format(Date(o.date)) else ""}\t${o.messageId}\t${o.references.joinToString(" ")}\t${o.bytes}\t${o.lines}\n"

        /** ¿Empieza como un archivo de GnuPG? Si no, puede ser el de texto. */
        fun looksEncrypted(first: ByteArray): Boolean =
            first.isNotEmpty() && (first[0].toInt() and 0x80 != 0 || String(first, Charsets.ISO_8859_1).startsWith("-----BEGIN PGP MESSAGE"))

        /** Abre [input] en [staging], una carpeta vacía. Si falla, lo que haya ahí no vale. */
        fun open(input: InputStream, staging: File, passphrase: String, progress: (Int) -> Unit = {}): Opened {
            var disk: IOException? = null
            try {
                val o = Symmetric.decrypt(BufferedInputStream(input, BUFFER), passphrase)
                val gz = GZIPInputStream(o.data, BUFFER)
                val tar = TarReader(gz)
                var count = 0
                while (true) {
                    val e = tar.next() ?: break
                    val path = e.path.removePrefix("./")
                    if (path.startsWith("/") || path.split('/').any { it == ".." } || '\u0000' in path) throw NotBackupException()
                    val wanted = CONFIG.matches(path) || LISTS.matches(path) || (ARTICLES.matches(path) && e.size <= MAX_FILE)
                    if (e.directory || !wanted) continue
                    val target = File(staging, path)
                    target.parentFile?.mkdirs()
                    val out = try {
                        target.outputStream()
                    } catch (x: IOException) {
                        throw x.also { disk = it }
                    }
                    out.use { f ->
                        tar.copyTo(object : OutputStream() {
                            override fun write(b: Int) = f.write(b)
                            override fun write(b: ByteArray, off: Int, len: Int) = try {
                                f.write(b, off, len)
                            } catch (x: IOException) {
                                throw x.also { disk = it }
                            }
                        })
                    }
                    target.setLastModified(e.modified)
                    progress(++count)
                }
                // Hasta el final de verdad: recién ahí se comprueba que nada cambió.
                val rest = ByteArray(8192)
                while (gz.read(rest) >= 0) Unit
                while (o.data.read(rest) >= 0) Unit
                if (!o.verified()) throw BackupPassphraseException()
            } catch (e: NotBackupException) {
                throw e
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw disk ?: BackupPassphraseException(e)
            }
            if (!File(staging, INFO).isFile || !File(staging, "config").isDirectory) throw NotBackupException()
            return Opened(staging)
        }
    }
}
