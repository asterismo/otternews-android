/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@Composable
fun OtterNewsApp(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val msg = vm.message
    LaunchedEffect(msg) {
        if (msg != null) {
            vm.message = null
            snackbar.showSnackbar(msg)
        }
    }
    BackHandler(enabled = vm.stack.size > 1) { vm.pop() }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
    ) {
        // A fresh state for every back-stack entry.
        key(vm.stack.size) {
            when (val s = vm.stack.last()) {
                Screen.Servers -> ServersScreen(vm)
                Screen.Log -> LogScreen(vm)
                Screen.About -> AboutScreen(vm)
                is Screen.EditServer -> EditServerScreen(vm, s.form)
                is Screen.Groups -> GroupsScreen(vm, s.server)
                is Screen.Topics -> TopicsScreen(vm, s.server, s.group)
                is Screen.TopicView -> TopicScreen(vm, s.server, s.group, s.topic)
                is Screen.Compose -> ComposeScreen(vm, s.server, s.group, s.replyTo)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
