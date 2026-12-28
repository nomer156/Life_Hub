package dev.lifehub.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.BuildConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun UpdateNotice(engine: UpdateEngine, openSettings: () -> Unit) {
    val state by engine.state.collectAsStateWithLifecycle()
    if (state.seen && state.release == null) return
    Card(onClick = openSettings, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when {
                    state.ready -> "Обновление загружено"
                    state.release != null -> "Доступно обновление"
                    else -> "Автообновление Life Hub"
                }, style = MaterialTheme.typography.titleSmall)
                Text(when {
                    state.ready -> "Перейти к установке"
                    state.release != null -> "Открыть настройки"
                    else -> "Можно включить в настройках"
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (state.release == null) TextButton(engine::dismissIntro) { Text("Скрыть") }
            else TextButton(openSettings) { Text("Открыть") }
        }
    }
}

@Composable
internal fun UpdatePanel(engine: UpdateEngine) {
    val context = LocalContext.current
    val status by engine.state.collectAsStateWithLifecycle()
    val release = status.release
    var consent by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(context.installAllowed()) }
    var installAfterGrant by remember { mutableStateOf(false) }
    var systemError by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        allowed = context.installAllowed()
        if (allowed && installAfterGrant && engine.state.value.ready) engine.start(Action.INSTALL)
        installAfterGrant = false
    }
    fun askSource(install: Boolean) {
        installAfterGrant = install
        systemError = runCatching {
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
        }.isFailure
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = context.installAllowed() }
    LaunchedEffect(engine) { engine.dismissIntro() }
    val available = status.busy == null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Автообновление", style = MaterialTheme.typography.titleMedium)
                    Text("Life Hub · " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall)
                }
                Switch(status.automatic, { if (it) consent = true else engine.automatic(false) })
            }
            if (status.automatic) {
                Text("Проверка и загрузка в безлимитной сети. Установка в фоне, если Android разрешит.",
                    style = MaterialTheme.typography.bodySmall)
                if (!allowed && Build.VERSION.SDK_INT >= 31 && !status.ready) {
                    OutlinedButton({ askSource(false) }, enabled = available) { Text("Разрешить установку") }
                }
            } else Text("Ручная проверка через GitHub. Данные Life Hub остаются на телефоне.",
                style = MaterialTheme.typography.bodySmall)
            if (release != null) {
                HorizontalDivider()
                Text("Версия ${release.name} · ${(release.size + 1_048_575L) / 1_048_576L} МБ",
                    style = MaterialTheme.typography.titleSmall)
                if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodySmall)
            }
            if (!available) {
                Text(status.busy.orEmpty())
                val pct = status.percent
                if (pct == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("$pct %", style = MaterialTheme.typography.labelSmall)
                }
            } else {
                val last = status.lastCheck
                val result = status.message ?: when {
                    status.ready -> "Файл проверен и готов к установке."
                    release == null && last > 0 -> "Установлена последняя проверенная версия."
                    else -> null
                }
                if (result != null) Text(result, style = MaterialTheme.typography.bodyMedium)
                if (last > 0) Text("Последняя проверка · " +
                    Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")),
                    style = MaterialTheme.typography.bodySmall)
                if (release != null) {
                    Button({
                        if (!status.ready) engine.start(Action.DOWNLOAD)
                        else if (context.installAllowed()) engine.start(Action.INSTALL)
                        else askSource(true)
                    }, Modifier.fillMaxWidth()) {
                        Text(if (!status.ready) "Скачать обновление" else if (allowed) "Установить" else "Разрешить и установить")
                    }
                }
                OutlinedButton({ systemError = false; engine.start(Action.CHECK) },
                    Modifier.fillMaxWidth()) { Text("Проверить обновления") }
                if (systemError) Text("Настройки источника недоступны на этом устройстве.")
                if (systemError || status.message != null) TextButton({
                    systemError = runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/nomer156/Life_Hub")))
                    }.isFailure
                }) { Text("Открыть GitHub в браузере") }
            }
        }
    }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("Обновлять Life Hub?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Примерно дважды в сутки Life Hub проверит GitHub и скачает новую версию в безлимитной сети. GitHub видит сетевой адрес. Записи и файлы не отправляются.")
                Text("После проверки подписи Life Hub попробует обновиться, когда приложение закрыто. Android может запросить разрешение или подтверждение. Настройку можно отключить в любой момент.")
            }
        },
        confirmButton = { TextButton({
            consent = false
            engine.automatic(true)
        }) { Text("Включить") } },
        dismissButton = { TextButton({ consent = false }) { Text("Отмена") } }
    )
}
