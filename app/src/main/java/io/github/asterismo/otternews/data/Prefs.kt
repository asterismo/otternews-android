/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.data

import io.github.asterismo.otternews.news.KeyFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class Settings(
    /** El tema abierto como árbol, en vez de conversación. */
    val tree: Boolean = false,
    val unreadOnly: Boolean = false,
    val expandQuotes: Boolean = false,
    val mono: Boolean = false,
    /** Cuántos artículos se bajan la primera vez que se abre un grupo. */
    val initialArticles: Int = 300,
    /** Los mensajes que no se abren en estos días se borran del teléfono. 0 es nunca. */
    val cacheDays: Int = 90,
    val wrap: Boolean = true,
    /** Revisar cada 15 minutos y avisar. */
    val check: Boolean = true,
    /** Los grupos enteros se bajan solo por Wi-Fi, o por una red que no se cobre. */
    val wifiOnly: Boolean = true,
    /** Ya se pidió permiso para avisar. */
    val asked: Boolean = false,
)

/** Las preferencias, con los nombres del otternews.conf del escritorio. */
class Prefs(private val file: File) {
    private val _settings = MutableStateFlow(read(KeyFile.load(file), ""))
    val settings: StateFlow<Settings> = _settings
    val now: Settings get() = _settings.value

    @Synchronized
    fun set(s: Settings) {
        val kf = KeyFile.load(file)
        write(kf, "", s)
        kf.save(file)
        _settings.value = s
    }

    /** Todo lo guardado, también lo que solo usa el escritorio. */
    @Synchronized
    fun raw(): KeyFile = KeyFile.load(file).also { write(it, "", now) }

    /** Suma o cambia lo que trae [from]. */
    @Synchronized
    fun merge(from: KeyFile, replace: Boolean = false) {
        val kf = if (replace) KeyFile() else KeyFile.load(file)
        for (g in from.groupNames) for (k in from.keys(g)) from.string(g, k)?.let { kf.set(g, k, it) }
        kf.save(file)
        reload()
    }

    @Synchronized
    fun reload() {
        _settings.value = read(KeyFile.load(file), "")
    }

    companion object {
        /** Lo que el escritorio no tiene. */
        private const val ANDROID = "android"

        /** [prefix] es «pref-» en el archivo de configuración exportado. */
        fun read(kf: KeyFile, prefix: String): Settings {
            val d = Settings()
            fun on(g: String, k: String, def: Boolean) = kf.int(prefix + g, k)?.let { it != 0 } ?: def
            return Settings(
                tree = on("vista", "modo", d.tree),
                unreadOnly = on("vista", "solo_no_leidos", d.unreadOnly),
                expandQuotes = on("vista", "citas_desplegadas", d.expandQuotes),
                mono = on("vista", "ancho_fijo", d.mono),
                initialArticles = (kf.int(prefix + "red", "articulos_iniciales") ?: d.initialArticles).coerceIn(10, 100_000),
                cacheDays = (kf.int(prefix + "red", "dias_cache") ?: d.cacheDays).coerceIn(0, 3650),
                wrap = on("redactar", "ajustar_lineas", d.wrap),
                check = on(ANDROID, "revisar", d.check),
                wifiOnly = on(ANDROID, "completos_solo_wifi", d.wifiOnly),
                asked = on(ANDROID, "permiso_pedido", d.asked),
            )
        }

        fun write(kf: KeyFile, prefix: String, s: Settings) {
            fun set(g: String, k: String, v: Boolean) = kf.set(prefix + g, k, if (v) 1 else 0)
            set("vista", "modo", s.tree)
            set("vista", "solo_no_leidos", s.unreadOnly)
            set("vista", "citas_desplegadas", s.expandQuotes)
            set("vista", "ancho_fijo", s.mono)
            kf.set(prefix + "red", "articulos_iniciales", s.initialArticles)
            kf.set(prefix + "red", "dias_cache", s.cacheDays)
            set("redactar", "ajustar_lineas", s.wrap)
            set(ANDROID, "revisar", s.check)
            set(ANDROID, "completos_solo_wifi", s.wifiOnly)
            set(ANDROID, "permiso_pedido", s.asked)
        }
    }
}
