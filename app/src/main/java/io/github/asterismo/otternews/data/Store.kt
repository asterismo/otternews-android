/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.asterismo.otternews.news.ActiveGroup
import io.github.asterismo.otternews.news.FeedEntries
import io.github.asterismo.otternews.news.FeedEntry
import io.github.asterismo.otternews.news.Overview
import io.github.asterismo.otternews.news.OverviewParser
import io.github.asterismo.otternews.news.Security

data class Server(
    val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int,
    /** null: vino sin cifrar de otro lado. No se conecta hasta que se elija cómo cifrar. */
    val security: Security?,
    val username: String = "",
    val password: String = "",
    val fromName: String = "",
    val fromEmail: String = "",
    val signature: String = "",
    /** Huella SHA-256 del certificado que aceptó la persona. */
    val acceptedCert: String? = null,
    val organization: String = "",
)

/** Un grupo de un servidor, o un canal RSS si [serverId] es [FEEDS]. */
data class GroupRow(
    val serverId: Long,
    val name: String,
    val description: String = "",
    val subscribed: Boolean = false,
    /** "y", "m" (moderado) o "n" (solo lectura). */
    val status: String = "y",
    val unread: Int = 0,
) {
    val isFeed: Boolean get() = serverId == FEEDS

    /** Cómo se llama en pantalla: el de un canal es su título. */
    val title: String get() = if (isFeed) description.ifEmpty { name } else name
    val moderated: Boolean get() = status.startsWith("m")
    val postingAllowed: Boolean get() = status.startsWith("y") || moderated

    companion object {
        /** El «servidor» de los canales RSS. */
        const val FEEDS = -1L
    }
}

/** Un canal RSS o Atom. Sus entradas se guardan como un grupo del «servidor» [GroupRow.FEEDS]. */
data class FeedRow(
    /** «canal-1», como en el escritorio: es el nombre del grupo. */
    val id: String,
    val title: String,
    val url: String,
    val site: String = "",
    /** El título lo pone el canal: no se le cambió el nombre. */
    val titleAuto: Boolean = true,
    val etag: String = "",
    val lastModified: String = "",
) {
    val encrypted: Boolean get() = url.startsWith("https:", ignoreCase = true)
}

/** Lo que se está escribiendo. Hay uno por mensaje que se responde, y uno por grupo para temas nuevos. */
data class Draft(
    val serverId: Long,
    val group: String,
    /** El Message-ID de lo que se responde, o "". */
    val replyTo: String = "",
    val newsgroups: String = "",
    val followupTo: String = "",
    val subject: String = "",
    val body: String = "",
    val references: List<String> = emptyList(),
    /** Con qué Message-ID se intentó publicar, si se intentó y no se sabe si llegó. */
    val attempted: String? = null,
    val updated: Long = 0,
)

/**
 * La copia local: servidores, lista de grupos, encabezados, artículos como llegaron y el .newsrc de cada servidor.
 * SQLite a mano, sin generar código: el esquema es chico.
 */
class Store(context: Context) : SQLiteOpenHelper(context, "otternews.db", null, 5) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE server (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL, host TEXT NOT NULL, port INTEGER NOT NULL, security TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '', password TEXT NOT NULL DEFAULT '',
                from_name TEXT NOT NULL DEFAULT '', from_email TEXT NOT NULL DEFAULT '',
                signature TEXT NOT NULL DEFAULT '', accepted_cert TEXT, organization TEXT NOT NULL DEFAULT '')""",
        )
        createCache(db)
        createDrafts(db)
        createFeeds(db)
    }

    private fun createFeeds(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE feed (
                id TEXT PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, site TEXT NOT NULL, title_auto INTEGER NOT NULL,
                etag TEXT NOT NULL DEFAULT '', last_modified TEXT NOT NULL DEFAULT '')""",
        )
        // Las entradas que ya se vieron, con su número.
        db.execSQL("CREATE TABLE feed_guid (feed TEXT NOT NULL, guid TEXT NOT NULL, number INTEGER NOT NULL, PRIMARY KEY (feed, guid))")
    }

    private fun createDrafts(db: SQLiteDatabase) = db.execSQL(
        """CREATE TABLE draft (
            server_id INTEGER NOT NULL, grp TEXT NOT NULL, reply_to TEXT NOT NULL, newsgroups TEXT NOT NULL,
            followup_to TEXT NOT NULL, subject TEXT NOT NULL, body TEXT NOT NULL, refs TEXT NOT NULL, attempted TEXT,
            updated INTEGER NOT NULL, PRIMARY KEY (server_id, grp, reply_to))""",
    )

    private fun createCache(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE grp (
                server_id INTEGER NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'y', PRIMARY KEY (server_id, name))""",
        )
        db.execSQL(
            """CREATE TABLE overview (
                server_id INTEGER NOT NULL, grp TEXT NOT NULL, number INTEGER NOT NULL,
                subject TEXT NOT NULL, author TEXT NOT NULL, date INTEGER NOT NULL,
                msgid TEXT NOT NULL, refs TEXT NOT NULL, bytes INTEGER NOT NULL, lines INTEGER NOT NULL,
                PRIMARY KEY (server_id, grp, number))""",
        )
        db.execSQL("CREATE INDEX overview_msgid ON overview (server_id, msgid)")
        db.execSQL(
            """CREATE TABLE article (
                server_id INTEGER NOT NULL, msgid TEXT NOT NULL, raw BLOB NOT NULL, used INTEGER NOT NULL,
                PRIMARY KEY (server_id, msgid))""",
        )
        db.execSQL("CREATE TABLE newsrc (server_id INTEGER PRIMARY KEY, content TEXT NOT NULL)")
    }

    /** Lo bajado se vuelve a bajar; los servidores y las suscripciones quedan. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE server ADD COLUMN accepted_cert TEXT")
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE server ADD COLUMN organization TEXT NOT NULL DEFAULT ''")
            val subs = db.rawQuery("SELECT server_id, name FROM grp WHERE subscribed = 1 ORDER BY name", null)
                .use { c -> c.map { c.getLong(0) to c.getString(1) } }.groupBy({ it.first }, { it.second })
            for (t in listOf("grp", "overview", "article", "readmark")) db.execSQL("DROP TABLE $t")
            createCache(db)
            for ((id, names) in subs) {
                db.insert("newsrc", null, ContentValues().apply {
                    put("server_id", id)
                    put("content", names.joinToString("") { "$it: \n" })
                })
            }
        }
        if (oldVersion < 4) createDrafts(db)
        if (oldVersion < 5) createFeeds(db)
    }

    // ------------------------------------------------------------------ servers

    fun servers(): List<Server> {
        val legacy = ArrayList<Server>()
        val list = readableDatabase.rawQuery("SELECT * FROM server ORDER BY id", null).use { c ->
            c.map {
                val stored = c.str("password")
                val s = Server(
                    id = c.long("id"), name = c.str("name"), host = c.str("host"), port = c.int("port"),
                    security = runCatching { Security.valueOf(c.str("security")) }.getOrNull(),
                    username = c.str("username"), password = SecretBox.decrypt(stored),
                    fromName = c.str("from_name"), fromEmail = c.str("from_email"), signature = c.str("signature"),
                    acceptedCert = c.str("accepted_cert").ifEmpty { null }, organization = c.str("organization"),
                )
                if (stored.isNotEmpty() && !SecretBox.isEncrypted(stored)) legacy += s
                s
            }
        }
        // Passwords saved in plain text by the first drafts: encrypt them now.
        legacy.forEach { saveServer(it) }
        return list
    }

    fun server(id: Long): Server? = servers().firstOrNull { it.id == id }

    fun saveServer(s: Server): Long {
        val v = ContentValues().apply {
            put("name", s.name); put("host", s.host); put("port", s.port); put("security", s.security?.name ?: UNENCRYPTED)
            put("username", s.username); put("password", SecretBox.encrypt(s.password))
            put("from_name", s.fromName); put("from_email", s.fromEmail); put("signature", s.signature)
            put("accepted_cert", s.acceptedCert); put("organization", s.organization)
        }
        return if (s.id == 0L) {
            writableDatabase.insertOrThrow("server", null, v)
        } else {
            writableDatabase.update("server", v, "id = ?", arrayOf(s.id.toString()))
            s.id
        }
    }

    fun deleteServer(id: Long) {
        val db = writableDatabase
        val arg = arrayOf(id.toString())
        db.transaction {
            for (t in listOf("grp", "overview", "article", "newsrc", "draft")) delete(t, "server_id = ?", arg)
            delete("server", "id = ?", arg)
        }
    }

    // ------------------------------------------------------------------- groups

    fun hasGroupList(serverId: Long): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM grp WHERE server_id = ? LIMIT 1", arrayOf(serverId.toString()))
            .use { it.moveToFirst() }

    /** La lista del servidor, sin suscripciones ni no leídos. */
    fun groups(serverId: Long): List<GroupRow> =
        readableDatabase.rawQuery("SELECT name, description, status FROM grp WHERE server_id = ? ORDER BY name", arrayOf(serverId.toString()))
            .use { c -> c.map { GroupRow(serverId, c.getString(0), c.getString(1), status = c.getString(2)) } }

    fun group(serverId: Long, name: String): GroupRow? =
        readableDatabase.rawQuery("SELECT description, status FROM grp WHERE server_id = ? AND name = ?", arrayOf(serverId.toString(), name))
            .use { c -> if (c.moveToFirst()) GroupRow(serverId, name, c.getString(0), status = c.getString(1)) else null }

    fun replaceGroupList(serverId: Long, active: List<ActiveGroup>, descriptions: Map<String, String>) {
        writableDatabase.transaction {
            delete("grp", "server_id = ?", arrayOf(serverId.toString()))
            for (g in active) {
                insertWithOnConflict("grp", null, ContentValues().apply {
                    put("server_id", serverId); put("name", g.name)
                    put("description", descriptions[g.name].orEmpty()); put("status", g.status)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    fun newsrc(serverId: Long): String =
        readableDatabase.rawQuery("SELECT content FROM newsrc WHERE server_id = ?", arrayOf(serverId.toString()))
            .use { c -> if (c.moveToFirst()) c.getString(0) else "" }

    fun saveNewsrc(serverId: Long, content: String) {
        writableDatabase.insertWithOnConflict("newsrc", null, ContentValues().apply {
            put("server_id", serverId); put("content", content)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ----------------------------------------------------------------- overview

    fun maxNumber(serverId: Long, group: String): Long =
        readableDatabase.rawQuery(
            "SELECT MAX(number) FROM overview WHERE server_id = ? AND grp = ?",
            arrayOf(serverId.toString(), group),
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L }

    fun insertOverviews(serverId: Long, group: String, list: List<Overview>) {
        if (list.isEmpty()) return
        writableDatabase.transaction {
            for (o in list) {
                insertWithOnConflict("overview", null, ContentValues().apply {
                    put("server_id", serverId); put("grp", group); put("number", o.number)
                    put("subject", o.subject); put("author", o.from); put("date", o.date)
                    put("msgid", o.messageId); put("refs", o.references.joinToString(" "))
                    put("bytes", o.bytes); put("lines", o.lines)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    /** Drop cached overview lines older than the server's low-water mark. */
    fun expireBelow(serverId: Long, group: String, low: Long) {
        writableDatabase.delete(
            "overview", "server_id = ? AND grp = ? AND number < ?",
            arrayOf(serverId.toString(), group, low.toString()),
        )
    }

    fun overviews(serverId: Long, group: String): List<Overview> =
        readableDatabase.rawQuery(
            "SELECT * FROM overview WHERE server_id = ? AND grp = ? ORDER BY number",
            arrayOf(serverId.toString(), group),
        ).use { c ->
            c.map {
                Overview(
                    number = c.long("number"), subject = c.str("subject"), from = c.str("author"),
                    date = c.long("date"), messageId = c.str("msgid"),
                    references = OverviewParser.parseReferences(c.str("refs")),
                    bytes = c.int("bytes"), lines = c.int("lines"),
                )
            }
        }

    fun numbers(serverId: Long, group: String): List<Long> =
        readableDatabase.rawQuery("SELECT number FROM overview WHERE server_id = ? AND grp = ?", arrayOf(serverId.toString(), group))
            .use { c -> c.map { c.getLong(0) } }

    /** En qué grupo está un mensaje. */
    fun groupOf(serverId: Long, msgid: String): String? =
        readableDatabase.rawQuery("SELECT grp FROM overview WHERE server_id = ? AND msgid = ? LIMIT 1", arrayOf(serverId.toString(), msgid))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Al desuscribirse o borrar un canal. */
    fun forgetGroup(serverId: Long, group: String) {
        val arg = arrayOf(serverId.toString(), group)
        writableDatabase.transaction {
            execSQL(
                """DELETE FROM article WHERE server_id = ?1 AND msgid IN (SELECT msgid FROM overview WHERE server_id = ?1 AND grp = ?2)
                   AND msgid NOT IN (SELECT msgid FROM overview WHERE server_id = ?1 AND grp <> ?2)""",
                arrayOf<Any>(serverId, group),
            )
            delete("overview", "server_id = ? AND grp = ?", arg)
        }
    }

    // ----------------------------------------------------------------- articles

    /** El artículo como llegó. */
    fun article(serverId: Long, msgid: String): ByteArray? =
        readableDatabase.rawQuery("SELECT raw FROM article WHERE server_id = ? AND msgid = ?", arrayOf(serverId.toString(), msgid))
            .use { c -> if (c.moveToFirst()) c.getBlob(0) else null }

    fun hasArticle(serverId: Long, msgid: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM article WHERE server_id = ? AND msgid = ?", arrayOf(serverId.toString(), msgid))
            .use { it.moveToFirst() }

    fun saveArticle(serverId: Long, msgid: String, raw: ByteArray, now: Long) {
        writableDatabase.insertWithOnConflict("article", null, ContentValues().apply {
            put("server_id", serverId); put("msgid", msgid); put("raw", raw); put("used", now)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Se abrió: no se borra por viejo. */
    fun touchArticle(serverId: Long, msgid: String, now: Long) {
        writableDatabase.update(
            "article", ContentValues().apply { put("used", now) }, "server_id = ? AND msgid = ?", arrayOf(serverId.toString(), msgid),
        )
    }

    /** Los artículos de los grupos que no se abrieron desde [before]. Los de los canales quedan: no se pueden volver a bajar. */
    fun expireArticles(before: Long) {
        writableDatabase.delete("article", "used < ? AND server_id <> ?", arrayOf(before.toString(), GroupRow.FEEDS.toString()))
    }

    /** El cifrado que terminó andando, si no era el que se había elegido. */
    fun setSecurity(id: Long, security: Security) {
        writableDatabase.update("server", ContentValues().apply { put("security", security.name) }, "id = ?", arrayOf(id.toString()))
    }

    // ------------------------------------------------------------------ canales

    fun feeds(): List<FeedRow> = readableDatabase.rawQuery("SELECT * FROM feed ORDER BY title COLLATE NOCASE", null).use { c ->
        c.map { FeedRow(c.str("id"), c.str("title"), c.str("url"), c.str("site"), c.int("title_auto") != 0, c.str("etag"), c.str("last_modified")) }
    }

    fun saveFeed(f: FeedRow) {
        writableDatabase.insertWithOnConflict("feed", null, ContentValues().apply {
            put("id", f.id); put("title", f.title); put("url", f.url); put("site", f.site); put("title_auto", if (f.titleAuto) 1 else 0)
            put("etag", f.etag); put("last_modified", f.lastModified)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Un número libre para un canal nuevo. */
    fun newFeedId(): String {
        val used = feeds().map { it.id }.toSet()
        return generateSequence(1) { it + 1 }.map { "canal-$it" }.first { it !in used }
    }

    fun deleteFeed(id: String) {
        forgetGroup(GroupRow.FEEDS, id)
        writableDatabase.transaction {
            delete("feed_guid", "feed = ?", arrayOf(id))
            delete("feed", "id = ?", arrayOf(id))
        }
    }

    /** Las entradas que ya se vieron de un canal, con su número. */
    fun guids(feed: String): Map<String, Long> =
        readableDatabase.rawQuery("SELECT guid, number FROM feed_guid WHERE feed = ? ORDER BY number", arrayOf(feed))
            .use { c -> c.map { c.getString(0) to c.getLong(1) } }.toMap()

    /** Guarda las entradas nuevas y deja las últimas [FeedEntries.MAX]. [present] son las que el canal todavía trae. */
    fun addEntries(feed: String, fresh: List<FeedEntry>, present: Set<String>, now: Long) {
        writableDatabase.transaction {
            for (e in fresh) {
                insertWithOnConflict("feed_guid", null, ContentValues().apply {
                    put("feed", feed); put("guid", e.guid); put("number", e.overview.number)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                saveArticle(GroupRow.FEEDS, e.overview.messageId, e.raw, now)
            }
            insertOverviews(GroupRow.FEEDS, feed, fresh.map { it.overview })
            val low = maxNumber(GroupRow.FEEDS, feed) - FeedEntries.MAX + 1
            for ((guid, n) in if (low > 1) guids(feed) else emptyMap()) {
                if (n >= low) continue
                delete("article", "server_id = ? AND msgid = ?", arrayOf(GroupRow.FEEDS.toString(), FeedEntries.messageId(feed, guid)))
                // Si el canal la sigue trayendo hay que acordarse, o volvería a aparecer como nueva.
                if (guid !in present) delete("feed_guid", "feed = ? AND guid = ?", arrayOf(feed, guid))
            }
            expireBelow(GroupRow.FEEDS, feed, low)
        }
    }

    // --------------------------------------------------------------- borradores

    fun drafts(): List<Draft> = readableDatabase.rawQuery("SELECT * FROM draft ORDER BY updated DESC", null).use { c ->
        c.map {
            Draft(
                c.long("server_id"), c.str("grp"), c.str("reply_to"), c.str("newsgroups"), c.str("followup_to"), c.str("subject"), c.str("body"),
                c.str("refs").split(' ').filter { it.isNotEmpty() }, c.str("attempted").ifEmpty { null }, c.long("updated"),
            )
        }
    }

    fun saveDraft(d: Draft) {
        writableDatabase.insertWithOnConflict("draft", null, ContentValues().apply {
            put("server_id", d.serverId); put("grp", d.group); put("reply_to", d.replyTo); put("newsgroups", d.newsgroups)
            put("followup_to", d.followupTo); put("subject", d.subject); put("body", d.body); put("refs", d.references.joinToString(" "))
            put("attempted", d.attempted); put("updated", d.updated)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteDraft(d: Draft) {
        writableDatabase.delete("draft", "server_id = ? AND grp = ? AND reply_to = ?", arrayOf(d.serverId.toString(), d.group, d.replyTo))
    }

    // ------------------------------------------------------------------ helpers

    private companion object {
        const val UNENCRYPTED = "NONE"
    }
}

private inline fun <T> Cursor.map(f: () -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += f()
    return out
}

private fun Cursor.str(col: String): String = getString(getColumnIndexOrThrow(col)) ?: ""
private fun Cursor.long(col: String): Long = getLong(getColumnIndexOrThrow(col))
private fun Cursor.int(col: String): Int = getInt(getColumnIndexOrThrow(col))

private inline fun SQLiteDatabase.transaction(block: SQLiteDatabase.() -> Unit) {
    beginTransaction()
    try {
        block()
        setTransactionSuccessful()
    } finally {
        endTransaction()
    }
}
