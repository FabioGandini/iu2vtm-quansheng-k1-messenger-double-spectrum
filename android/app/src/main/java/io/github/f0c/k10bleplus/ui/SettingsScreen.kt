package io.github.f0c.k10bleplus.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import io.github.f0c.k10bleplus.R
import io.github.f0c.k10bleplus.protocol.K10StockSettings
import io.github.f0c.k10bleplus.store.RadioViewModel
import io.github.f0c.k10bleplus.store.SettingsSource
import io.github.f0c.k10bleplus.ui.theme.K10Blue
import io.github.f0c.k10bleplus.ui.theme.K10Green
import io.github.f0c.k10bleplus.ui.theme.K10Orange
import io.github.f0c.k10bleplus.ui.theme.K10Red

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: RadioViewModel) {
    var showFirmwareGuide by remember { mutableStateOf(false) }

    if (showFirmwareGuide) {
        FirmwareGuideScreen(onBack = { showFirmwareGuide = false })
        return
    }

    val context = LocalContext.current
    val bleState by vm.ble.state.collectAsState()
    val isBusy by vm.isBusy.collectAsState()
    val progress by vm.progress.collectAsState()
    val settings by vm.stockSettings.collectAsState()
    val settingsSource by vm.settingsSource.collectAsState()
    val settingsDirty by vm.settingsDirty.collectAsState()
    val logs by vm.logs.collectAsState()
    val calBackup by vm.calibrationBackup.collectAsState()
    val calSha by vm.calibrationSha256.collectAsState()

    var showLogs by remember { mutableStateOf(false) }
    var langMenu by remember { mutableStateOf(false) }
    var squelchMenu by remember { mutableStateOf(false) }
    var fLockMenu by remember { mutableStateOf(false) }

    val calExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val data = calBackup ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                vm.appendLog("Calibration exported")
            } catch (_: Exception) {
            }
        }
    }

    val languages = listOf(
        "" to "System",
        "en" to "English",
        "zh-CN" to "简体中文",
        "zh-TW" to "繁體中文",
        "ja" to "日本語",
        "es" to "Español",
        "fr" to "Français"
    )

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.tab_settings), fontWeight = FontWeight.SemiBold) })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Connection & Language
            SectionLabel(stringResource(R.string.settings_app_section))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.setShowBleSheet(true) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.settings_ble_row), modifier = Modifier.weight(1f))
                        Text(
                            if (bleState.isConnected) stringResource(R.string.ble_short_on) else stringResource(R.string.ble_idle),
                            color = if (bleState.isConnected) K10Green else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { langMenu = true }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.settings_language), modifier = Modifier.weight(1f))
                        val currentTag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                        val label = languages.firstOrNull { it.first == currentTag }?.second ?: "System"
                        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
                            languages.forEach { (tag, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    langMenu = false
                                    val list = if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                                    else LocaleListCompat.forLanguageTags(tag)
                                    AppCompatDelegate.setApplicationLocales(list)
                                })
                            }
                        }
                    }
                }
            }

            // 2. Radio Settings Read / Write
            SectionLabel(stringResource(R.string.settings_radio_section))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.status))
                        Text(
                            when (settingsSource) {
                                SettingsSource.DEFAULTS -> stringResource(R.string.settings_not_read)
                                SettingsSource.RADIO -> if (settingsDirty) stringResource(R.string.settings_dirty) else stringResource(R.string.settings_synced)
                                SettingsSource.FILE -> "File"
                            },
                            color = if (settingsSource == SettingsSource.RADIO && !settingsDirty) K10Green else K10Orange,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { vm.readRadioSettings() },
                            enabled = bleState.isConnected && !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.ch_read_radio), maxLines = 1)
                        }
                        Button(
                            onClick = { vm.writeRadioSettings() },
                            enabled = bleState.isConnected && !isBusy && settingsSource != SettingsSource.DEFAULTS,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Upload, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.ch_write_radio), maxLines = 1)
                        }
                    }
                    if (isBusy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())

                    HorizontalDivider()

                    // Key radio parameters
                    Row(Modifier.fillMaxWidth().clickable { squelchMenu = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_squelch), modifier = Modifier.weight(1f))
                        Text("${settings.squelch}", fontFamily = FontFamily.Monospace)
                        DropdownMenu(expanded = squelchMenu, onDismissRequest = { squelchMenu = false }) {
                            (0..9).forEach { q ->
                                DropdownMenuItem(text = { Text("$q") }, onClick = {
                                    vm.updateStockSettings { it.copy(squelch = q) }
                                    squelchMenu = false
                                })
                            }
                        }
                    }
                    ToggleRow(stringResource(R.string.settings_dual_watch), settings.dualWatch) { v ->
                        vm.updateStockSettings { it.copy(dualWatch = v) }
                    }
                    ToggleRow(stringResource(R.string.settings_cross_band), settings.crossBand) { v ->
                        vm.updateStockSettings { it.copy(crossBand = v) }
                    }
                    ToggleRow(stringResource(R.string.settings_key_beep), settings.keyBeep) { v ->
                        vm.updateStockSettings { it.copy(keyBeep = v) }
                    }
                    ToggleRow(stringResource(R.string.settings_tail_elim), settings.tailEliminate) { v ->
                        vm.updateStockSettings { it.copy(tailEliminate = v) }
                    }
                    ToggleRow(stringResource(R.string.settings_lcd_invert), settings.lcdInvert) { v ->
                        vm.updateStockSettings { it.copy(lcdInvert = v) }
                    }
                    ToggleRow("GNSS", settings.gpsEnable) { v ->
                        vm.updateStockSettings { it.copy(gpsEnable = v) }
                    }
                    ToggleRow(stringResource(R.string.settings_ble_enable), settings.bleEnable) { v ->
                        vm.updateStockSettings { it.copy(bleEnable = v) }
                    }

                    OutlinedTextField(
                        value = settings.bootMsgLine1,
                        onValueChange = { v -> vm.updateStockSettings { it.copy(bootMsgLine1 = v.take(15)) } },
                        label = { Text(stringResource(R.string.settings_boot_line1)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.bootMsgLine2,
                        onValueChange = { v -> vm.updateStockSettings { it.copy(bootMsgLine2 = v.take(15)) } },
                        label = { Text(stringResource(R.string.settings_boot_line2)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(Modifier.fillMaxWidth().clickable { fLockMenu = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_tx_band), modifier = Modifier.weight(1f))
                        Text(
                            K10StockSettings.F_LOCK_NAMES.getOrElse(settings.fLock) { "Default" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        DropdownMenu(expanded = fLockMenu, onDismissRequest = { fLockMenu = false }) {
                            K10StockSettings.F_LOCK_NAMES.forEachIndexed { idx, name ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    vm.updateStockSettings { it.copy(fLock = idx) }
                                    fLockMenu = false
                                })
                            }
                        }
                    }
                }
            }

            // 3. Firmware Guide
            SectionLabel(stringResource(R.string.settings_firmware_section))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth().clickable { showFirmwareGuide = true }
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_firmware_guide), modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // 4. Factory Calibration Backup
            SectionLabel(stringResource(R.string.settings_calibration_section))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { vm.backupCalibrationSector() },
                            enabled = bleState.isConnected && !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Shield, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.backup))
                        }
                        OutlinedButton(
                            onClick = { calExporter.launch("k10_calibration_0x020000.bin") },
                            enabled = calBackup != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.export))
                        }
                    }
                    if (calSha.isNotEmpty()) {
                        Text("SHA-256: ${calSha.take(16)}...", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = K10Green)
                    }
                    Text(
                        stringResource(R.string.settings_calibration_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 5. Diagnostics Logs
            SectionLabel(stringResource(R.string.settings_diagnostics))
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("K10 Logs", logs.joinToString("\n")))
                            },
                            enabled = logs.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.copy))
                        }
                        OutlinedButton(
                            onClick = { vm.clearLogs() },
                            enabled = logs.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, tint = K10Red)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.clear), color = K10Red)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { showLogs = !showLogs }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.settings_logs_count, logs.size), modifier = Modifier.weight(1f))
                        Text(if (showLogs) "▲" else "▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (showLogs) {
                        logs.takeLast(40).reversed().forEach { line ->
                            Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FirmwareGuideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val flasherUrl = "https://f0c.github.io/uv-k10-pro-flasher/"
    val steps = listOf(
        stringResource(R.string.fw_step_1),
        stringResource(R.string.fw_step_2),
        stringResource(R.string.fw_step_3),
        stringResource(R.string.fw_step_4),
        stringResource(R.string.fw_step_5),
        stringResource(R.string.fw_step_6),
        stringResource(R.string.fw_step_7)
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_firmware_guide)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.fw_notice_title), fontWeight = FontWeight.Bold, color = K10Orange)
                    Text(stringResource(R.string.fw_notice_body), style = MaterialTheme.typography.bodySmall)
                }
            }

            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    steps.forEachIndexed { idx, text ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${idx + 1}.", fontWeight = FontWeight.Bold, color = K10Blue)
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            Button(
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(flasherUrl))) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.OpenInBrowser, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(flasherUrl)
            }
        }
    }
}
