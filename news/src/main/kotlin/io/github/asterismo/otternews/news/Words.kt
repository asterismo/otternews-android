/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

/** Lo que el módulo agrega a los textos, en el idioma de la persona. La app lo carga al arrancar. */
data class Words(
    /** «%s» es el autor. */
    val wrote: String = "%s wrote:",
    val someone: String = "Someone",
    val noSubject: String = "(no subject)",
    /** «%s» es la descripción. */
    val imageNamed: String = "[image: %s]",
    val image: String = "[image]",
    val links: String = "Links:",
    /** Nombre, tipo y tamaño. */
    val attachment: String = "[Attachment not shown: %s (%s, %s)]",
    val unnamed: String = "unnamed",
) {
    companion object {
        @Volatile
        var current = Words()
    }
}
