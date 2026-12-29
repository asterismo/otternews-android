/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import android.app.Application
import android.content.res.Configuration
import io.github.asterismo.otternews.data.NewsRepository
import io.github.asterismo.otternews.news.Words
import kotlin.concurrent.thread

class OtterApp : Application() {
    /** Uno solo para toda la app: las pantallas y la revisión de fondo comparten conexiones. */
    val repo: NewsRepository by lazy { NewsRepository(this) }

    val support by lazy { Support(this) }

    override fun onCreate() {
        super.onCreate()
        loadWords()
        repo.cleanUp()
        thread { CheckWorker.schedule(this, repo.prefs.now.check) }
    }

    /** Cambió el idioma del teléfono. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        loadWords()
    }

    private fun loadWords() {
        Words.current = Words(
            wrote = getString(R.string.word_wrote),
            someone = getString(R.string.word_someone),
            noSubject = getString(R.string.word_no_subject),
            imageNamed = getString(R.string.word_image_named),
            image = getString(R.string.word_image),
            links = getString(R.string.word_links),
            attachment = getString(R.string.word_attachment),
            unnamed = getString(R.string.word_unnamed),
        )
    }
}
