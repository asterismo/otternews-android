/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.asterismo.otternews.ui.MainViewModel
import io.github.asterismo.otternews.ui.OtterNewsApp
import io.github.asterismo.otternews.ui.OtterTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            OtterTheme { OtterNewsApp(vm) }
        }
        // Al recrearse por un giro llega el mismo pedido, que ya se atendió.
        if (savedInstanceState == null) vm.handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.handle(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.repo.visible(true)
        CheckWorker.clear(this)
        (application as OtterApp).support.opened()
    }

    override fun onStop() {
        super.onStop()
        vm.repo.visible(false)
        vm.saveUnfinished()
    }
}
