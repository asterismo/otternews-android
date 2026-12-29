/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate

/** Colaborar con el desarrollo: la dirección y cuándo recordarlo. Los datos quedan solo en el teléfono. */
class Support(context: Context) {
    private val prefs = context.getSharedPreferences("colaborar", Context.MODE_PRIVATE)

    /** Vacía: no se ve ni la sección ni el aviso. */
    var url by mutableStateOf(URL)

    /** El aviso está para mostrar. */
    var asking by mutableStateOf(false)
        private set

    /** La app se abrió; cuenta una vez por día. */
    fun opened(today: Long = LocalDate.now().toEpochDay()) {
        if (prefs.getBoolean(DONE, false)) return
        var days = prefs.getInt(DAYS, 0)
        val first = if (days == 0) today else prefs.getLong(FIRST, today)
        if (days == 0 || prefs.getLong(LAST, 0) != today) days++
        prefs.edit().putLong(FIRST, first).putLong(LAST, today).putInt(DAYS, days).apply()
        asking = today - first >= WAIT && days >= USES
    }

    /** No vuelve a aparecer: ya lo vio, o ya abrió la sección. */
    fun done() {
        asking = false
        prefs.edit().clear().putBoolean(DONE, true).apply()
    }

    companion object {
        /** La página de PayPal. Falta cargarla. */
        const val URL = ""

        /** Días desde el primer uso, y días distintos en que se usó. */
        const val WAIT = 14L
        const val USES = 10

        private const val DONE = "listo"
        private const val FIRST = "primero"
        private const val LAST = "ultimo"
        private const val DAYS = "dias"
    }
}
