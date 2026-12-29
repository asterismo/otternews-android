/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** De punta a punta, contra el servidor de juguete del escritorio: agregar, leer, buscar y responder. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RecorridoTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun s(id: Int) = rule.activity.getString(id)

    private fun wait(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 30_000)

    private fun tap(text: String) {
        wait(text)
        rule.onAllNodesWithText(text, substring = true).onFirst().performClick()
    }

    private fun icon(id: Int) {
        rule.waitUntilAtLeastOneExists(hasContentDescription(s(id)), 30_000)
        rule.onNode(hasContentDescription(s(id))).performClick()
    }

    private fun field(label: Int) = rule.onNode(hasSetTextAction() and hasText(s(label))).performScrollTo()

    @Test
    fun recorrido() {
        val server = InstrumentationRegistry.getArguments().getString("servidor")
        assumeTrue("Sin servidor de prueba", server != null)
        val (host, port) = server!!.split(':')

        icon(R.string.more_options)
        tap(s(R.string.about))
        wait(s(R.string.source_code))
        icon(R.string.back)

        icon(R.string.server_add)
        field(R.string.name_optional).performTextInput("Nutria")
        field(R.string.server).performTextInput(host)
        field(R.string.port).performTextReplacement(port)
        field(R.string.password).performTextInput("un secreto")
        field(R.string.full_name).performTextInput("Zoe")
        field(R.string.email_public).performTextInput("zoe@nutria.test")
        // Se eligió SSL/TLS en un puerto de STARTTLS, con un certificado autofirmado y de otro nombre.
        rule.onNode(hasText(s(R.string.test_and_save))).performScrollTo().performClick()
        wait(s(R.string.cert_title))
        wait(s(R.string.cert_wrong_name))
        rule.onNode(hasText(s(R.string.cert_accept))).performClick()

        // Quedó con el cifrado que anduvo, y la contraseña no está a la vista en la base de datos.
        wait("$host:$port · STARTTLS")
        val stored = rule.activity.openOrCreateDatabase("otternews.db", 0, null).use { db ->
            db.rawQuery("SELECT password FROM server", null).use { it.moveToFirst(); it.getString(0) }
        }
        assertTrue(stored.startsWith("ks1:"))
        assertFalse("un secreto" in stored)

        icon(R.string.more_options)
        tap(s(R.string.log))
        wait("STARTTLS")
        icon(R.string.back)

        tap("Nutria")
        rule.waitUntilAtLeastOneExists(hasText("tilde.anuncios"), 30_000)
        rule.onNode(hasSetTextAction()).performTextInput("programacion")
        tap("tilde.programacion")
        wait("GTK+ 2 en 2026")
        icon(R.string.topic_search)
        rule.onNode(hasSetTextAction()).performTextInput("gtk")
        rule.onAllNodesWithText("GTK+ 2 en 2026").onLast().performClick()
        wait("En Slackware 15 viene completo")
        tap(s(R.string.reply))
        wait("Beto wrote:")
        rule.onNode(hasSetTextAction() and hasText("Beto wrote:", substring = true)).performTextInput("Respuesta desde el emulador")
        icon(R.string.send)
        rule.waitUntilDoesNotExist(hasText(s(R.string.compose_note)), 30_000)
        wait("En Slackware 15 viene completo")
    }
}
