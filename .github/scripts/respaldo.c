/* respaldo.c - los respaldos de Android, contra el código del escritorio
 *
 *   respaldo crear DIR    arma una instalación y exporta DIR/escritorio.conf y DIR/escritorio.gpg
 *   respaldo sumar DIR    importa DIR/android.conf y cuenta lo que quedó
 *   respaldo abrir DIR    abre DIR/android.gpg, lo carga y cuenta lo que quedó
 *
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#include <string.h>
#include <glib/gstdio.h>
#include "backup.h"
#include "feeds.h"
#include "migrate.h"
#include "mime.h"
#include "newsrc.h"
#include "offline.h"
#include "otternews.h"
#include "prefs.h"
#include "server.h"
#include "store.h"

/* g_print cambia las letras según el idioma del sistema */
#define g_print printf
#define CLAVE "una clave con ñandúes"

static void
fallar(GError *e)
{
    if (e) {
        g_printerr("%s\n", e->message);
        exit(1);
    }
}

static void
guardar(const char *sid, const char *msgid, const char *art)
{
    GBytes *b = g_bytes_new(art, strlen(art));
    g_assert_true(store_save_article(sid, msgid, b));
    g_bytes_unref(b);
}

static void
crear(const char *dir)
{
    GError     *e = NULL;
    Server     *s = server_new();
    GPtrArray  *l = g_ptr_array_new();
    GroupInfo   gi = { 0 };
    const char *over = "7\tHola =?UTF-8?Q?=C3=B1?=\tAna <ana@tilde.club>\tMon, 7 Dec 2026 13:00:00 +0000\t<a@b>\t<x@y>\t120\t3\n"
                       "8\tOtro\tJos\xe9 <j@b>\tMon, 7 Dec 2026 14:00:00 +0000\t<c@d>\t\t90\t2\n";

    s->host = g_strdup("news.tilde.club");
    s->name = g_strdup("El club; con #cosas");
    s->port = 119;
    s->security = SEC_STARTTLS;
    s->user = g_strdup("ana");
    s->password = g_strdup(" secreto\\n=;ñ ");
    s->remember_password = TRUE;
    s->tls_fpr = g_strdup("AB:CD");
    s->fullname = g_strdup("Ana Ñandú");
    s->email = g_strdup("ana@tilde.club");
    s->organization = g_strdup("Tilde");
    s->signature = g_strdup("ana\n  ~tilde");
    servers_add(s);
    s = server_new();
    s->host = g_strdup("viejo.test");
    s->port = 119;
    s->security = SEC_NONE;
    servers_add(s);
    fallar((servers_save(&e), e));
    newsrc_set_subscribed(newsrc_get("servidor-1"), "tilde.club", TRUE);
    newsrc_mark_range(newsrc_get("servidor-1"), "tilde.club", 1, 7, TRUE);
    offline_set("servidor-1", "tilde.club", TRUE);
    offline_save(NULL);
    feeds_add("https://cielo.test/rss?a=1", "Cielo austral", "https://cielo.test/");
    newsrc_mark_range(newsrc_get(OTTER_FEEDS_ID), "canal-1", 1, 1, TRUE);
    fallar((feeds_save(&e), e));
    newsrc_save_all();
    prefs.view = VIEW_TREE;
    prefs.initial_articles = 1234;
    prefs.refresh_minutes = 7;
    prefs_save();

    gi.name = "tilde.club";
    gi.desc = "El grupo del club";
    gi.low = 1;
    gi.high = 8;
    gi.status = 'm';
    g_ptr_array_add(l, &gi);
    store_save_grouplist("servidor-1", l);
    store_append_over("servidor-1", "tilde.club", over, strlen(over));
    store_set_range("servidor-1", "tilde.club", 7, 8);
    guardar("servidor-1", "<a@b>", "Message-ID: <a@b>\nSubject: Hola\n\ncuerpo\n");
    over = "1\tNebulosa\tCielo austral\tMon, 7 Dec 2026 13:00:00 +0000\t<e1@canal.otternews>\t\t50\t2\n";
    store_append_over(OTTER_FEEDS_ID, "canal-1", over, strlen(over));
    guardar(OTTER_FEEDS_ID, "<e1@canal.otternews>", "Message-ID: <e1@canal.otternews>\nX-Link: https://cielo.test/1\n\nEntrada\n");
    {
        char *p = store_group_file(OTTER_FEEDS_ID, "canal-1", "guids");
        store_write_file(p, "1\tnebulosa ñ\n", strlen("1\tnebulosa ñ\n"));
        g_free(p);
        p = store_group_file(OTTER_FEEDS_ID, "canal-1", "http");
        store_write_file(p, "[http]\netag=\"v1\"\nlast_modified=ayer\n", strlen("[http]\netag=\"v1\"\nlast_modified=ayer\n"));
        g_free(p);
    }
    fallar((backup_export(g_build_filename(dir, "escritorio.conf", NULL), TRUE, &e), e));
    fallar((migrate_export_to(g_build_filename(dir, "escritorio.gpg", NULL), CLAVE, TRUE, &e), e));
}

static void
contar(void)
{
    guint i, j;
    for (i = 0; i < servers_get()->len; i++) {
        Server    *s = servers_get()->pdata[i];
        GPtrArray *ov = store_load_over(s->id, "tilde.club");
        char      *sig = g_strescape(s->signature ? s->signature : "", "áéíóúñÁÉÍÓÚÑ");
        g_print("%s|%s|%s|%d|%d|%s|%s|%s|%s|%s|%s|%s|%d\n", s->id, s->name, s->host, s->port, s->security, s->user, s->password ? s->password : "-",
                s->tls_fpr ? s->tls_fpr : "-", s->fullname, s->email, s->organization, sig, offline_get(s->id, "tilde.club"));
        g_print("newsrc %s", newsrc_to_text(newsrc_get(s->id)));
        for (j = 0; j < ov->len; j++) {
            Overview *o = ov->pdata[j];
            GBytes   *b = store_load_article(s->id, o->msgid);
            g_print("%d|%s|%s|%" G_GINT64_FORMAT "|%s|%s\n", (int) o->number, o->subject, o->from, (gint64) o->date, o->msgid,
                    b ? strstr(g_strndup(g_bytes_get_data(b, NULL), g_bytes_get_size(b)), "\n\n") + 2 : "-");
        }
        ov = store_load_grouplist(s->id);
        for (j = 0; j < ov->len; j++)
            g_print("grupo %s|%c|%s\n", ((GroupInfo *) ov->pdata[j])->name, ((GroupInfo *) ov->pdata[j])->status, ((GroupInfo *) ov->pdata[j])->desc);
    }
    for (i = 0; i < feeds_get()->len; i++) {
        FeedConf  *f = feeds_get()->pdata[i];
        GPtrArray *ov = store_load_over(OTTER_FEEDS_ID, f->id);
        char      *g = NULL;
        g_file_get_contents(store_group_file(OTTER_FEEDS_ID, f->id, "guids"), &g, NULL, NULL);
        g_print("%s|%s|%s|%s|%d|%d|%s", f->id, f->title, f->url, f->site ? f->site : "-", f->title_auto, (int) ov->len, g ? g : "\n");
    }
    g_print("rss %s\n", newsrc_to_text(newsrc_get(OTTER_FEEDS_ID)));
    g_print("prefs %d %d %d %d\n", prefs.view, prefs.initial_articles, prefs.refresh_minutes, prefs.wrap_compose);
}

int
main(int argc, char **argv)
{
    const char *dir = argc > 2 ? argv[2] : ".", *que = argc > 1 ? argv[1] : "";
    char       *base = g_build_filename(dir, que, NULL), *conf = g_build_filename(base, "conf", NULL), *datos = g_build_filename(base, "datos", NULL);
    GError     *e = NULL;

    g_setenv("XDG_CONFIG_HOME", conf, TRUE);
    g_setenv("XDG_DATA_HOME", datos, TRUE);
    g_setenv("GNUPGHOME", base, TRUE);
    g_mkdir_with_parents(conf, 0700);
    g_mkdir_with_parents(datos, 0700);
    g_chmod(base, 0700);
    if (!strcmp(que, "abrir")) {
        char *st = g_build_filename(base, "abierto", NULL);
        g_mkdir(st, 0700);
        if (!migrate_unpack(g_build_filename(dir, "android.gpg", NULL), CLAVE, st, &e))
            fallar(e);
        g_assert_cmpint(g_rename(g_build_filename(st, "config", NULL), otter_config_dir()), ==, 0);
        g_assert_cmpint(g_rename(g_build_filename(st, "cache", NULL), otter_data_dir()), ==, 0);
    }
    prefs_load();
    servers_load();
    feeds_load();
    offline_load();
    if (!strcmp(que, "crear")) {
        crear(dir);
        return 0;
    }
    if (!strcmp(que, "sumar")) {
        guint a, u;
        if (!backup_import(g_build_filename(dir, "android.conf", NULL), TRUE, &a, &u, &e))
            fallar(e);
        g_print("agregados %u, al día %u\n", a, u);
    }
    contar();
    return 0;
}
