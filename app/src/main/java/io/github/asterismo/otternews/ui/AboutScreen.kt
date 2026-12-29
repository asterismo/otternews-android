/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.BuildConfig
import io.github.asterismo.otternews.R

private const val SOURCE_URL = "https://github.com/asterismo/otternews-android"

@Composable
fun AboutScreen(vm: MainViewModel) {
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = stringResource(R.string.about),
            subtitle = stringResource(R.string.version, BuildConfig.VERSION_NAME),
            onBack = { vm.pop() },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.about_text), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodyMedium)
            ClickCard(onClick = { uri.openUri(SOURCE_URL) }) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.source_code), style = MaterialTheme.typography.titleSmall)
                    Text(SOURCE_URL.removePrefix("https://"), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
