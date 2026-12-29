/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.news.LogKind
import io.github.asterismo.otternews.news.LogLine
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

private fun LogLine.format(): String {
    val arrow = when (kind) {
        LogKind.INFO -> "·"
        LogKind.SEND -> "→"
        LogKind.RECV -> "←"
        LogKind.ERROR -> "✗"
    }
    return "${clock.format(Date(time))} $who $proto $arrow $text"
}

/** El registro de conexiones: qué se habló con cada servidor, sin contraseñas ni mensajes. */
@Composable
fun LogScreen(vm: MainViewModel) {
    var lines by remember { mutableStateOf(vm.repo.log.since()) }
    val list = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(Unit) {
        if (lines.isNotEmpty()) list.scrollToItem(lines.size - 1)
        while (true) {
            delay(1000)
            val now = vm.repo.log.since()
            if (now.lastOrNull()?.seq == lines.lastOrNull()?.seq) continue
            val atEnd = !list.canScrollForward
            lines = now
            // Acompaña lo nuevo solo si ya estaba al final.
            if (atEnd && now.isNotEmpty()) list.scrollToItem(now.size - 1)
        }
    }
    Column(Modifier.fillMaxSize()) {
        AppBar(title = stringResource(R.string.log), onBack = { vm.pop() }) {
            OverflowMenu(
                listOf(
                    R.string.copy_all to { clipboard.setText(AnnotatedString(lines.joinToString("\n") { it.format() })) },
                    R.string.clear to {
                        vm.repo.log.clear()
                        lines = emptyList()
                    },
                ),
            )
        }
        if (lines.isEmpty()) {
            EmptyState(stringResource(R.string.log_empty))
        } else {
            SelectionContainer {
                LazyColumn(state = list, contentPadding = PaddingValues(12.dp)) {
                    items(lines, key = { it.seq }) {
                        Text(
                            it.format(), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp,
                            color = when (it.kind) {
                                LogKind.ERROR -> MaterialTheme.colorScheme.error
                                LogKind.SEND -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onBackground
                            },
                        )
                    }
                }
            }
        }
    }
}
