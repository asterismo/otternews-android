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
import androidx.compose.ui.test.performImeAction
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
        rule.onAllNodes(hasContentDescription(s(id))).onFirst().performClick()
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

        tap(s(R.string.welcome_other))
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

        // Recién agregado: elegir grupos.
        wait("tilde.anuncios")
        rule.onNode(hasSetTextAction()).performTextInput("PROGRAMACION")
        rule.onNode(hasContentDescription(rule.activity.getString(R.string.subscribe_to, "tilde.programacion"))).performClick()
        icon(R.string.back)

        // La contraseña no queda a la vista en la base de datos.
        wait("Nutria")
        val stored = rule.activity.openOrCreateDatabase("otternews.db", 0, null).use { db ->
            db.rawQuery("SELECT password FROM server", null).use { it.moveToFirst(); it.getString(0) }
        }
        assertTrue(stored.startsWith("ks1:"))
        assertFalse("un secreto" in stored)

        icon(R.string.more_options)
        tap(s(R.string.log))
        wait("GROUP tilde.programacion")
        icon(R.string.back)

        tap("tilde.programacion")
        wait("GTK+ 2 en 2026")
        icon(R.string.topic_search)
        rule.onNode(hasSetTextAction()).performTextInput("gtk")
        rule.onAllNodesWithText("GTK+ 2 en 2026").onLast().performClick()
        // Lo que se filtró sigue resaltado en el tema.
        wait("En Slackware 15 viene completo")
        icon(R.string.search_close)
        tap(s(R.string.reply))
        val wrote = s(R.string.word_wrote).substringAfter("%1\$s").trim()
        wait(wrote)
        rule.onNode(hasSetTextAction() and hasText(wrote, substring = true)).performTextInput("Respuesta desde el emulador")
        // Salir lo deja en los borradores, y responder de nuevo lo retoma.
        icon(R.string.back)
        tap(s(R.string.reply))
        wait("Respuesta desde el emulador")
        icon(R.string.send)
        rule.waitUntilDoesNotExist(hasText(s(R.string.compose_note)), 30_000)
        icon(R.string.back)
        icon(R.string.back)

        icon(R.string.search_all)
        rule.onNode(hasSetTextAction()).performTextInput("SLACKWARE")
        rule.onNode(hasSetTextAction()).performImeAction()
        wait("GTK+ 2 en 2026")
        icon(R.string.back)

        // Un canal, a partir de la página que lo anuncia y con el aviso de que no va cifrado.
        rule.waitUntilDoesNotExist(hasText(s(R.string.posted)), 30_000) // tapa el botón
        icon(R.string.add)
        tap(s(R.string.feed_add))
        rule.onNode(hasSetTextAction()).performTextInput("http://$host:11180/")
        tap(s(R.string.feed_search))
        wait(s(R.string.feed_plain))
        tap(s(R.string.feed_add_anyway))
        tap("La Nebulosa de la Tarántula")
        wait("Nube Mayor[1]")
        wait(s(R.string.open_page))
        icon(R.string.back)
        icon(R.string.back)
        wait(s(R.string.feeds))

        icon(R.string.more_options)
        tap(s(R.string.preferences))
        wait(s(R.string.pref_mono))
    }
}
