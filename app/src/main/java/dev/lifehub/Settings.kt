package dev.lifehub

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lifehub.storage.LifeDatabase

private val LocalAppLock = compositionLocalOf { mutableStateOf(false) }

@Composable
fun PrivacyGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("privacy", Context.MODE_PRIVATE) }
    val enabled = remember { mutableStateOf(prefs.getBoolean("lock", false)) }
    var locked by remember { mutableStateOf(enabled.value) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && enabled.value) locked = true
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val unlock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) locked = false
    }
    val state = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (locked) {
        Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_logo), null, Modifier.size(84.dp))
            Text("Life Hub", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(20.dp))
            val manager = context.getSystemService(KeyguardManager::class.java)
            if (manager?.isDeviceSecure == true) {
                Button({
                    @Suppress("DEPRECATION")
                    val intent = manager.createConfirmDeviceCredentialIntent("Life Hub", "Подтвердите вход")
                    if (intent != null) unlock.launch(intent)
                }) { Text("Разблокировать") }
            } else Text("Установите блокировку экрана в настройках телефона.")
        }
    } else CompositionLocalProvider(LocalAppLock provides enabled) {
        state.SaveableStateProvider("hub", content)
    }
}

@Composable
fun Settings(db: LifeDatabase, back: () -> Unit, onRestored: () -> Unit) {
    val context = LocalContext.current
    val secure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
    val enabled = LocalAppLock.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(back) { Text("‹  Сегодня") }
        Text("Настройки", style = MaterialTheme.typography.headlineLarge)
        (context.applicationContext as? UpdateChannel)?.SettingsPanel()
        val theme = LocalAppearance.current
        Text("Оформление", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("system" to "Система", "light" to "Светлое", "dark" to "Тёмное").forEach { (id, label) ->
                FilterChip(theme.value == id, { theme.value = id }, { Text(label) })
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Блокировка при выходе", style = MaterialTheme.typography.titleMedium)
                    Text(if (secure) "Вход по коду экрана телефона" else "Сначала задайте код на телефоне")
                }
                Switch(enabled.value, {
                    context.getSharedPreferences("privacy", Context.MODE_PRIVATE).edit().putBoolean("lock", it).apply()
                    enabled.value = it
                }, enabled = secure)
            }
        }
        OutlinedButton({
            context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("Уведомления Android") }
        Text("Данные хранятся на устройстве. Удаление приложения удаляет локальные записи и ключи.")
        HorizontalDivider()
        dev.lifehub.backup.BackupPanel(db, onRestored)
        Text("Life Hub · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelLarge)
        var about by remember { mutableStateOf(false) }
        OutlinedButton({ about = true }) { Text("О данных и компонентах") }
        if (about) {
            var license by remember { mutableStateOf("NOTICE.txt") }
            val credits by produceState("", license) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.assets.open("ocr/$license").bufferedReader().use { it.readText() }
                }
            }
            AlertDialog(onDismissRequest = { about = false },
                title = { Text("Распознавание на устройстве") },
                text = {
                    Column {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            for (name in listOf("NOTICE.txt","LICENSE","tesseract-LICENSE.txt","leptonica-LICENSE.txt","libpng-LICENSE.txt","IJG-README.txt"))
                                TextButton({ license = name }) { Text(name.substringBefore(".txt")) }
                        }
                        key(license) { Text(credits, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                confirmButton = { TextButton({ about = false }) { Text("Закрыть") } })
        }
        Text("Распознавание текста выполняется на устройстве. Проверяйте найденные даты и номера по оригиналу.")
    }
}
