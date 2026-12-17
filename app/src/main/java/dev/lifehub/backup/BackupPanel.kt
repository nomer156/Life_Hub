package dev.lifehub.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.ArchiveStore
import dev.lifehub.storage.LifeDatabase
import kotlinx.coroutines.*

private fun requireLocal(app: Context, uri: Uri) {
    require(uri.scheme == "content" && uri.authority == "com.android.externalstorage.documents")
    val id = if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri)
        else DocumentsContract.getDocumentId(uri)
    require(id.startsWith("primary:") && DocumentsContract.isDocumentUri(app, uri) ||
        id.startsWith("primary:") && DocumentsContract.isTreeUri(uri))
}

@Composable
fun BackupPanel(db: LifeDatabase) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    // Ask for the password after the picker. Neither URI nor password belongs in saved state.
    var pending by remember { mutableStateOf<Uri?>(null) }
    var importing by remember { mutableStateOf(false) }
    var repeated by remember { mutableStateOf("") }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                password = ""
                repeated = ""
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun start(uri: Uri?, restore: Boolean) {
        if (uri == null || busy) return
        val pass = password
        pending = null
        repeated = ""
        password = ""
        busy = true
        message = ""
        scope.launch {
            try {
                message = withContext(Dispatchers.IO) {
                    requireLocal(app, uri)
                    val resolver = app.contentResolver
                    val store = ArchiveStore(app)
                    if (restore) {
                        checkNotNull(resolver.openInputStream(uri)).buffered().use {
                            Portable.restore(db, store, pass, it)
                        }
                        "Восстановлено. Проверьте сигналы напоминаний на главной."
                    } else {
                        val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                        val name = "LifeHub-${System.currentTimeMillis()}.lhb"
                        val dest = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name))
                        try {
                            requireLocal(app, dest)
                            checkNotNull(resolver.openOutputStream(dest)).buffered().use {
                                Portable.export(db, store, pass, it)
                            }
                        } catch (failure: Throwable) {
                            runCatching { DocumentsContract.deleteDocument(resolver, dest) }
                            throw failure
                        }
                        "Копия сохранена в выбранной папке · $name"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Проверьте пароль, свободное место и локальную папку. Восстановление только в пустое хранилище."
            } finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { importing = false; pending = it }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importing = true; pending = it }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Зашифрованная копия", style = MaterialTheme.typography.titleMedium)
        Text("Записи и все версии файлов. Выберите подпапку внутренней памяти без автосинхронизации. Копия останется вне приложения. Пароль восстановить нельзя.", style = MaterialTheme.typography.bodySmall)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button({ export.launch(null) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Сохранить в папку") }
        OutlinedButton({ restore.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Восстановить из файла") }
        if (message.isNotEmpty()) Text(message)
    }
    fun dismiss() {
        pending = null
        password = ""
        repeated = ""
    }
    if (pending != null) AlertDialog(onDismissRequest = ::dismiss,
        title = { Text(if (importing) "Восстановить копию?" else "Создать копию?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (importing) "Только в пустое хранилище. Укажите пароль своей копии."
                    else "Пароль понадобится для восстановления. Не храните его рядом с копией.")
                OutlinedTextField(password, { password = it.take(256) }, Modifier.fillMaxWidth(),
                    label = { Text("Пароль от 12 символов") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (!importing) OutlinedTextField(repeated, { repeated = it.take(256) }, Modifier.fillMaxWidth(),
                    label = { Text("Повторите пароль") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = {
            TextButton({ start(pending, importing) },
                enabled = password.length >= 12 && (importing || password == repeated)) {
                Text(if (importing) "Восстановить" else "Создать")
            }
        },
        dismissButton = { TextButton(::dismiss) { Text("Отмена") } })
}
