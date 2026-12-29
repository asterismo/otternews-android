/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R

@Composable
fun SupportScreen(vm: MainViewModel) {
    Column(Modifier.fillMaxSize()) {
        AppBar(title = stringResource(R.string.support), onBack = { vm.pop() })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.support_text), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.support_optional), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { vm.open(vm.support.url) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.support_paypal)) }
        }
    }
}

/** El aviso del inicio. Sale una sola vez, después de un tiempo de uso. */
@Composable
fun SupportCard(vm: MainViewModel) {
    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.support_invite), Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.align(Alignment.End).padding(horizontal = 6.dp)) {
            TextButton(onClick = { vm.support.done() }) { Text(stringResource(R.string.support_not_now)) }
            TextButton(onClick = { vm.openSupport() }) { Text(stringResource(R.string.support)) }
        }
    }
}
