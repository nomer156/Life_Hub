package dev.lifehub

import androidx.compose.runtime.Composable

/** Only a directly distributed build supplies an updater. No access to app records is needed. */
internal interface UpdateChannel {
    @Composable fun SettingsPanel()
    @Composable fun Notice(openSettings: () -> Unit)
}
