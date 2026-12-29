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
import io.github.asterismo.otternews.news.Article
import io.github.asterismo.otternews.news.Headers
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
)

data class GroupRow(
    val serverId: Long,
    val name: String,
    val description: String,
    val subscribed: Boolean,
    val postingAllowed: Boolean,
    val unread: Int = 0,
)

/**
 * Local cache: servers, the group list, overview lines, article bodies and read marks.
 * Plain SQLite on purpose (no annotation processing), the schema is small.
 */
class Store(context: Context) : SQLiteOpenHelper(context, "otternews.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE server (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL, host TEXT NOT NULL, port INTEGER NOT NULL, security TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '', password TEXT NOT NULL DEFAULT '',
                from_name TEXT NOT NULL DEFAULT '', from_email TEXT NOT NULL DEFAULT '',
                signature TEXT NOT NULL DEFAULT '', accepted_cert TEXT)"""
        )
        db.execSQL(
            """CREATE TABLE grp (
                server_id INTEGER NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
                subscribed INTEGER NOT NULL DEFAULT 0, posting INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (server_id, name))"""
        )
        db.execSQL(
            """CREATE TABLE overview (
                server_id INTEGER NOT NULL, grp TEXT NOT NULL, number INTEGER NOT NULL,
                subject TEXT NOT NULL, author TEXT NOT NULL, date INTEGER NOT NULL,
                msgid TEXT NOT NULL, refs TEXT NOT NULL, bytes INTEGER NOT NULL, lines INTEGER NOT NULL,
                PRIMARY KEY (server_id, grp, number))"""
        )
        db.execSQL("CREATE INDEX overview_msgid ON overview (server_id, msgid)")
        db.execSQL(
            """CREATE TABLE article (
                server_id INTEGER NOT NULL, msgid TEXT NOT NULL, headers TEXT NOT NULL, body TEXT NOT NULL,
                PRIMARY KEY (server_id, msgid))"""
        )
        db.execSQL(
            """CREATE TABLE readmark (
                server_id INTEGER NOT NULL, msgid TEXT NOT NULL, PRIMARY KEY (server_id, msgid))"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE server ADD COLUMN accepted_cert TEXT")
    }

    // ------------------------------------------------------------------ servers

    fun servers(): List<Server> {
        val legacy = ArrayList<Server>()
        val list = readableDatabase.rawQuery("SELECT * FROM server ORDER BY name COLLATE NOCASE", null).use { c ->
            c.map {
                val stored = c.str("password")
                val s = Server(
                    id = c.long("id"), name = c.str("name"), host = c.str("host"), port = c.int("port"),
                    security = runCatching { Security.valueOf(c.str("security")) }.getOrNull(),
                    username = c.str("username"), password = SecretBox.decrypt(stored),
                    fromName = c.str("from_name"), fromEmail = c.str("from_email"), signature = c.str("signature"),
                    acceptedCert = c.str("accepted_cert").ifEmpty { null },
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
            put("accepted_cert", s.acceptedCert)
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
            for (t in listOf("grp", "overview", "article", "readmark")) delete(t, "server_id = ?", arg)
            delete("server", "id = ?", arg)
        }
    }

    // ------------------------------------------------------------------- groups

    fun hasGroupList(serverId: Long): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM grp WHERE server_id = ? LIMIT 1", arrayOf(serverId.toString()))
            .use { it.moveToFirst() }

    fun groups(serverId: Long, subscribedOnly: Boolean): List<GroupRow> {
        val sql = """
            SELECT g.name, g.description, g.subscribed, g.posting,
              (SELECT COUNT(*) FROM overview o WHERE o.server_id = g.server_id AND o.grp = g.name
                 AND NOT EXISTS (SELECT 1 FROM readmark r WHERE r.server_id = o.server_id AND r.msgid = o.msgid)) AS unread
            FROM grp g WHERE g.server_id = ? ${if (subscribedOnly) "AND g.subscribed = 1" else ""}
            ORDER BY g.name"""
        return readableDatabase.rawQuery(sql, arrayOf(serverId.toString())).use { c ->
            c.map {
                GroupRow(
                    serverId = serverId, name = c.str("name"), description = c.str("description"),
                    subscribed = c.int("subscribed") == 1, postingAllowed = c.int("posting") == 1,
                    unread = c.int("unread"),
                )
            }
        }
    }

    /** Replace the server's group list, keeping subscriptions. */
    fun replaceGroupList(serverId: Long, active: List<ActiveGroup>, descriptions: Map<String, String>) {
        val subscribed = groups(serverId, subscribedOnly = true).map { it.name }.toSet()
        writableDatabase.transaction {
            delete("grp", "server_id = ?", arrayOf(serverId.toString()))
            for (g in active) {
                insertWithOnConflict("grp", null, ContentValues().apply {
                    put("server_id", serverId); put("name", g.name)
                    put("description", descriptions[g.name].orEmpty())
                    put("subscribed", if (g.name in subscribed) 1 else 0)
                    put("posting", if (g.postingAllowed) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    fun setSubscribed(serverId: Long, group: String, subscribed: Boolean) {
        writableDatabase.update(
            "grp", ContentValues().apply { put("subscribed", if (subscribed) 1 else 0) },
            "server_id = ? AND name = ?", arrayOf(serverId.toString(), group),
        )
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

    // ------------------------------------------------------------ articles/read

    fun article(serverId: Long, msgid: String): Article? =
        readableDatabase.rawQuery(
            "SELECT headers, body FROM article WHERE server_id = ? AND msgid = ?",
            arrayOf(serverId.toString(), msgid),
        ).use { c ->
            if (!c.moveToFirst()) null else Article(decodeHeaders(c.getString(0)), c.getString(1))
        }

    fun saveArticle(serverId: Long, msgid: String, a: Article) {
        writableDatabase.insertWithOnConflict("article", null, ContentValues().apply {
            put("server_id", serverId); put("msgid", msgid)
            put("headers", encodeHeaders(a.headers)); put("body", a.body)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Message-IDs of downloaded articles whose text contains [query] (case-insensitive for ASCII). */
    fun searchBodies(serverId: Long, query: String): Set<String> {
        val pattern = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return readableDatabase.rawQuery(
            "SELECT msgid FROM article WHERE server_id = ? AND body LIKE ? ESCAPE '\\'",
            arrayOf(serverId.toString(), pattern),
        ).use { c -> c.map { c.getString(0) }.toSet() }
    }

    fun readIds(serverId: Long): Set<String> =
        readableDatabase.rawQuery("SELECT msgid FROM readmark WHERE server_id = ?", arrayOf(serverId.toString()))
            .use { c -> c.map { c.getString(0) }.toSet() }

    fun markRead(serverId: Long, ids: Collection<String>) {
        if (ids.isEmpty()) return
        writableDatabase.transaction {
            for (id in ids) {
                insertWithOnConflict("readmark", null, ContentValues().apply {
                    put("server_id", serverId); put("msgid", id)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    /** El cifrado que terminó andando, si no era el que se había elegido. */
    fun setSecurity(id: Long, security: Security) {
        writableDatabase.update("server", ContentValues().apply { put("security", security.name) }, "id = ?", arrayOf(id.toString()))
    }

    // ------------------------------------------------------------------ helpers

    private companion object {
        const val UNENCRYPTED = "NONE"
    }

    private fun encodeHeaders(h: Headers): String =
        h.list.joinToString("\n") { (k, v) -> k + ": " + v.replace("\n", " ").replace("\r", "") }

    private fun decodeHeaders(s: String): Headers =
        Headers(s.split('\n').mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i) to l.substring(i + 1).trim()
        })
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
