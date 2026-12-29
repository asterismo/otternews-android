/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.news.BackupPassphraseException
import io.github.asterismo.otternews.news.ConfigText
import io.github.asterismo.otternews.news.FullBackup
import io.github.asterismo.otternews.news.NotBackupException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Exportar e importar. Sigue mientras la pantalla esté en la pila, aunque se gire el teléfono. */
class BackupForm(private val vm: MainViewModel) {
    sealed interface State {
        data object Idle : State
        class Working(@StringRes val text: Int, val count: Int = 0) : State
        class Done(val text: String) : State

        /** Un archivo de configuración, para sumar. */
        class Config(val file: ConfigText) : State

        /** Hace falta la contraseña; [wrong] si ya se probó una. */
        class Locked(val from: Uri, val wrong: Boolean) : State
        class Ready(val file: FullBackup.Opened) : State
        class Failed(val text: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set
    var pass by mutableStateOf("")
    var again by mutableStateOf("")
    var importPass by mutableStateOf("")
    var messages by mutableStateOf(true)
    var withPrefs by mutableStateOf(true)
    var previous by mutableStateOf<Long?>(null)
        private set
    private var job: Job? = null

    /** A mitad de reemplazar no se puede dejar. */
    var applying by mutableStateOf(false)
        private set
    val valid: Boolean get() = pass.length >= MIN_PASSPHRASE && pass == again

    init {
        vm.viewModelScope.launch { previous = vm.repo.previous() }
    }

    private fun day() = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
    val configName: String get() = "otternews-configuracion-${day()}.conf"
    val allName: String get() = "otternews-todo-${day()}.tar.gz.gpg"

    fun exportConfig(resolver: ContentResolver, to: Uri) = run(State.Working(R.string.backup_saving)) {
        writing(resolver, to) { it.write(vm.repo.exportConfig().toByteArray()) }
        State.Done(vm.text(R.string.backup_config_saved))
    }

    fun exportAll(resolver: ContentResolver, to: Uri) = run(State.Working(R.string.backup_saving)) {
        writing(resolver, to) { out -> vm.repo.exportAll(out, pass, messages, counting(R.string.backup_saving)) }
        pass = ""
        again = ""
        State.Done(vm.text(R.string.backup_all_saved))
    }

    private suspend fun writing(resolver: ContentResolver, to: Uri, block: suspend (OutputStream) -> Unit) {
        try {
            withContext(Dispatchers.IO) { (resolver.openOutputStream(to, "wt") ?: throw IOException("Could not open the file")).use { block(it) } }
        } catch (e: Exception) {
            // Un respaldo a medias no sirve y confunde.
            runCatching { DocumentsContract.deleteDocument(resolver, to) }
            throw e
        }
    }

    /** El de texto o el cifrado: se reconoce solo. */
    fun open(resolver: ContentResolver, from: Uri, passphrase: String?) = run(State.Working(R.string.backup_opening)) {
        fun input() = resolver.openInputStream(from) ?: throw IOException("Could not open the file")
        withContext(Dispatchers.IO) {
            val head = ByteArray(64)
            val n = input().use { it.read(head) }.coerceAtLeast(0)
            when {
                !FullBackup.looksEncrypted(head.copyOf(n)) -> {
                    val data = input().use { it.readNBytesCompat(MAX_CONFIG) }
                    State.Config(ConfigText.read(String(data)) ?: throw NotBackupException())
                }
                passphrase == null -> State.Locked(from, wrong = false)
                else -> try {
                    val o = input().use { vm.repo.openAll(it, passphrase, counting(R.string.backup_opening)) }
                    importPass = ""
                    State.Ready(o)
                } catch (_: BackupPassphraseException) {
                    State.Locked(from, wrong = true)
                }
            }
        }
    }

    private fun InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun merge(c: ConfigText) = run(State.Working(R.string.backup_applying)) {
        val (added, updated) = vm.repo.importConfig(c, withPrefs)
        val open = vm.repo.servers.value.orEmpty().any { it.security == null }
        State.Done(listOfNotNull(vm.text(R.string.backup_merged, added, updated), if (open) vm.text(R.string.backup_unencrypted) else null).joinToString("\n\n"))
    }

    fun apply(b: FullBackup.Opened) = replacing {
        vm.repo.applyAll(b, counting(R.string.backup_applying))
        vm.text(R.string.backup_imported)
    }

    fun askRestore() {
        vm.ask = Ask(vm.text(R.string.backup_previous_title), vm.text(R.string.backup_previous_text), R.string.backup_previous_ok) {
            replacing {
                vm.repo.restorePrevious()
                vm.text(R.string.backup_restored)
            }
        }
    }

    fun forgetPrevious() {
        vm.ask = Ask(vm.text(R.string.backup_forget_title), null, R.string.delete) {
            vm.viewModelScope.launch {
                vm.repo.forgetPrevious()
                previous = null
            }
        }
    }

    private fun replacing(block: suspend () -> String) {
        applying = true
        run(State.Working(R.string.backup_applying)) {
            try {
                State.Done(block())
            } finally {
                applying = false
                previous = vm.repo.previous()
            }
        }
    }

    fun cancel() {
        if (applying) return
        job?.cancel()
        vm.repo.forgetOpened()
        importPass = ""
        state = State.Idle
    }

    /** Cuenta en pantalla, sin redibujar por cada mensaje, y corta si se canceló. */
    private fun counting(@StringRes text: Int): (Int) -> Unit {
        var last = 0L
        val mine = job
        return { n ->
            if (mine?.isCancelled == true) throw CancellationException()
            val now = System.currentTimeMillis()
            if (now - last > REFRESH_MS) {
                last = now
                state = State.Working(text, n)
            }
        }
    }

    private fun run(during: State, block: suspend () -> State) {
        state = during
        job = vm.viewModelScope.launch(start = CoroutineStart.LAZY) {
            state = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                State.Failed(vm.friendly(e))
            }
        }
        job?.start()
    }

    companion object {
        const val MIN_PASSPHRASE = 8
        private const val REFRESH_MS = 200L
        private const val MAX_CONFIG = 32 * 1024 * 1024
    }
}

@Composable
fun BackupScreen(vm: MainViewModel, form: BackupForm) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val saveConfig = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) form.exportConfig(resolver, uri)
    }
    val saveAll = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) form.exportAll(resolver, uri)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) form.open(resolver, uri, null)
    }
    fun leave() {
        if (form.applying) return
        if (form.state is BackupForm.State.Idle || form.state is BackupForm.State.Done) vm.pop() else form.cancel()
    }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().imePadding()) {
        AppBar(stringResource(R.string.backup), onBack = { leave() }, busy = form.state is BackupForm.State.Working)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = form.state) {
                BackupForm.State.Idle -> Start(form, { saveConfig.launch(form.configName) }, { saveAll.launch(form.allName) }, { pick.launch(arrayOf("*/*")) })
                is BackupForm.State.Working -> {
                    Text(stringResource(s.text))
                    if (s.count > 0) Text(pluralStringResource(R.plurals.backup_messages_count, s.count, s.count), style = MaterialTheme.typography.bodySmall)
                    if (!form.applying) Cancel(form)
                }
                is BackupForm.State.Done -> {
                    Text(s.text)
                    Button(onClick = { vm.pop() }) { Text(stringResource(R.string.ok)) }
                }
                is BackupForm.State.Config -> {
                    Summary(s.file.date, s.file.servers.map { it.name }, s.file.feeds.map { it.title })
                    Text(stringResource(R.string.backup_merge_text))
                    Toggle(form.withPrefs, { form.withPrefs = it }, R.string.backup_with_prefs)
                    Button(onClick = { form.merge(s.file) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_merge)) }
                    Cancel(form)
                }
                is BackupForm.State.Locked -> {
                    Text(stringResource(R.string.backup_locked))
                    Secret(form.importPass, { form.importPass = it }, R.string.password, if (s.wrong) stringResource(R.string.backup_wrong) else null)
                    Button(onClick = { form.open(resolver, s.from, form.importPass) }, enabled = form.importPass.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.backup_open))
                    }
                    Cancel(form)
                }
                is BackupForm.State.Ready -> {
                    val b = s.file.backup
                    Summary(listOf(s.file.date, s.file.host).filter { it.isNotEmpty() }.joinToString(" · "), b.servers.values.map { it.name }, b.feeds.values.map { it.title })
                    Text(stringResource(R.string.backup_replace_text), color = MaterialTheme.colorScheme.error)
                    if (b.servers.values.any { it.security == null }) Note(stringResource(R.string.backup_unencrypted))
                    Button(onClick = { form.apply(s.file) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_replace)) }
                    Cancel(form)
                }
                is BackupForm.State.Failed -> {
                    Text(s.text, color = MaterialTheme.colorScheme.error)
                    Button(onClick = { form.cancel() }) { Text(stringResource(R.string.ok)) }
                }
            }
        }
    }
}

@Composable
private fun Cancel(form: BackupForm) = TextButton(onClick = { form.cancel() }) { Text(stringResource(R.string.cancel)) }

@Composable
private fun Summary(from: String, servers: List<String>, feeds: List<String>) {
    Text(stringResource(R.string.backup_from, from), style = MaterialTheme.typography.titleSmall)
    Text((servers + feeds).joinToString("\n") { "• $it" })
}

@Composable
private fun Secret(value: String, onChange: (String) -> Unit, label: Int, error: String?) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(stringResource(label)) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), isError = error != null, supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Start(form: BackupForm, onConfig: () -> Unit, onAll: () -> Unit, onImport: () -> Unit) {
    Heading(R.string.backup_import)
    Text(stringResource(R.string.backup_import_text))
    OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_choose)) }
    form.previous?.let {
        Text(stringResource(R.string.backup_previous, DateUtils.formatDateTime(LocalContext.current, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)))
        Row {
            TextButton(onClick = { form.askRestore() }) { Text(stringResource(R.string.backup_previous_ok)) }
            TextButton(onClick = { form.forgetPrevious() }) { Text(stringResource(R.string.delete)) }
        }
    }
    HorizontalDivider()
    Heading(R.string.backup_config)
    Text(stringResource(R.string.backup_config_text))
    OutlinedButton(onClick = onConfig, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_config)) }
    HorizontalDivider()
    Heading(R.string.backup_all)
    Text(stringResource(R.string.backup_all_text))
    Toggle(form.messages, { form.messages = it }, R.string.backup_with_messages)
    val short = form.pass.isNotEmpty() && form.pass.length < BackupForm.MIN_PASSPHRASE
    Secret(form.pass, { form.pass = it }, R.string.backup_password, if (short) stringResource(R.string.backup_short) else null)
    Secret(form.again, { form.again = it }, R.string.backup_again, if (form.again.isNotEmpty() && form.again != form.pass) stringResource(R.string.backup_differ) else null)
    OutlinedButton(onClick = onAll, enabled = form.valid, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_all)) }
}
