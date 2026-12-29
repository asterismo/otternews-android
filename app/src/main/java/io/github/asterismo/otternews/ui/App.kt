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
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.asterismo.otternews.R

@Composable
fun OtterNewsApp(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val msg = vm.message
    LaunchedEffect(msg) {
        if (msg != null) {
            snackbar.showSnackbar(msg)
            if (vm.message == msg) vm.message = null
        }
    }
    BackHandler(enabled = vm.stack.size > 1) { vm.pop() }

    // Cada pantalla de la pila guarda dónde estaba, y lo olvida al salir.
    val holder = rememberSaveableStateHolder()
    val seen = remember { HashSet<Int>() }
    val ids = vm.stack.map { it.id }
    LaunchedEffect(ids) {
        (seen - ids.toSet()).forEach { holder.removeState(it) }
        seen.clear()
        seen.addAll(ids)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
    ) {
        val entry = vm.stack.last()
        holder.SaveableStateProvider(entry.id) {
            when (val s = entry.screen) {
                Screen.Home -> HomeScreen(vm)
                Screen.Log -> LogScreen(vm)
                Screen.About -> AboutScreen(vm)
                Screen.Support -> SupportScreen(vm)
                Screen.Preferences -> PreferencesScreen(vm)
                Screen.Drafts -> DraftsScreen(vm)
                is Screen.AddFeed -> AddFeedScreen(vm, s.form)
                is Screen.Backup -> BackupScreen(vm, s.form)
                Screen.Search -> SearchScreen(vm)
                is Screen.EditServer -> EditServerScreen(vm, s.form)
                is Screen.Groups -> GroupsScreen(vm, s.serverId)
                is Screen.Topics -> TopicsScreen(vm, s.serverId, s.group)
                is Screen.TopicView -> TopicScreen(vm, s)
                is Screen.Compose -> ComposeScreen(vm, s.form)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    vm.ask?.let { ask ->
        AlertDialog(
            onDismissRequest = { vm.ask = null },
            title = { Text(ask.title) },
            text = ask.text?.let { { Text(it) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.ask = null
                        ask.action()
                    },
                ) { Text(stringResource(ask.ok)) }
            },
            dismissButton = { TextButton(onClick = { vm.ask = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
