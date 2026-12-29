/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.asterismo.otternews.data.Server
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** El aviso para colaborar sale una vez, cuando corresponde, y no vuelve. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ColaborarTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OtterApp
    private val support = app.support

    private fun s(id: Int) = rule.activity.getString(id)

    private fun reset() = app.getSharedPreferences("colaborar", 0).edit().clear().commit()

    @Before
    @After
    fun vaciar() = runBlocking {
        for (s in app.repo.store.servers()) app.repo.deleteServer(s)
        reset()
        rule.runOnUiThread { support.url = Support.URL }
    }

    @Test
    fun aviso() {
        // Diez días distintos, pero en menos de dos semanas.
        for (d in 100L..109L) support.opened(d)
        support.opened(109)
        assertFalse(support.asking)
        support.opened(113)
        assertFalse(support.asking)
        support.opened(114)
        assertTrue(support.asking)

        // Dos semanas, pero casi sin usarla.
        reset()
        for (d in 100L..108L) support.opened(d)
        support.opened(108)
        assertFalse(support.asking)
        support.opened(200)
        assertTrue(support.asking)

        runBlocking { app.repo.saveServer(Server(0, "Nutria", "nutria.test", 563, null)) }
        rule.waitUntilAtLeastOneExists(hasText("Nutria"), 30_000)
        rule.runOnUiThread { support.url = "" }
        rule.onNodeWithText(s(R.string.support_invite)).assertDoesNotExist()
        rule.runOnUiThread { support.url = "https://colaborar.invalid/" }
        rule.waitUntilAtLeastOneExists(hasText(s(R.string.support_invite)), 10_000)
        rule.onNodeWithText(s(R.string.support)).performClick()
        rule.waitUntilAtLeastOneExists(hasText(s(R.string.support_paypal)), 10_000)
        rule.onNode(hasContentDescription(s(R.string.back))).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Nutria"), 10_000)
        rule.onNodeWithText(s(R.string.support_invite)).assertDoesNotExist()
        support.opened(300)
        assertFalse(support.asking)
    }
}
