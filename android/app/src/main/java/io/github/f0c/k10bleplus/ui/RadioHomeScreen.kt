package io.github.f0c.k10bleplus.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import java.io.File
import io.github.f0c.k10bleplus.R
import io.github.f0c.k10bleplus.audio.AudioRecording
import io.github.f0c.k10bleplus.audio.AudioStreamState
import io.github.f0c.k10bleplus.protocol.AprsDirection
import io.github.f0c.k10bleplus.store.RadioViewModel
import io.github.f0c.k10bleplus.store.VfoLiveState
import io.github.f0c.k10bleplus.ui.theme.K10Blue
import io.github.f0c.k10bleplus.ui.theme.K10Green
import io.github.f0c.k10bleplus.ui.theme.K10Orange
import io.github.f0c.k10bleplus.ui.theme.K10Purple
import io.github.f0c.k10bleplus.ui.theme.K10Red
import io.github.f0c.k10bleplus.ui.theme.K10Teal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioHomeScreen(vm: RadioViewModel) {
    var showAudioDetail by remember { mutableStateOf(false) }

    if (showAudioDetail) {
        AudioDetailScreen(vm = vm, onBack = { showAudioDetail = false })
        return
    }

    val bleState by vm.ble.state.collectAsState()
    val banner by vm.statusBanner.collectAsState()
    val settings by vm.stockSettings.collectAsState()
    val vfoA by vm.vfoA.collectAsState()
    val vfoB by vm.vfoB.collectAsState()
    val rssiA by vm.rssiDbmA.collectAsState()
    val rssiB by vm.rssiDbmB.collectAsState()
    val noise by vm.noiseLevel.collectAsState()
    val glitch by vm.glitchLevel.collectAsState()
    val batV by vm.batteryVoltage.collectAsState()
    val batPct by vm.batteryPercent.collectAsState()
    val currentTune by vm.currentTuneMHz.collectAsState()
    val isBusy by vm.isBusy.collectAsState()
    val packets by vm.packets.collectAsState()

    var freqInput by remember { mutableStateOf(String.format(Locale.US, "%.5f", currentTune)) }
    var stepKHz by remember { mutableDoubleStateOf(12.5) }
    var stepMenuExpanded by remember { mutableStateOf(false) }
    val stepOptions = listOf(2.5, 5.0, 6.25, 10.0, 12.5, 25.0, 50.0)

    LaunchedEffect(currentTune) {
        freqInput = String.format(Locale.US, "%.5f", currentTune)
    }

    DisposableEffect(Unit) {
        vm.startAutoPolling()
        onDispose { vm.stopAutoPolling() }
    }

    val stepLabel = if (stepKHz % 1.0 == 0.0) String.format(Locale.US, "%.0f kHz", stepKHz)
    else String.format(Locale.US, "%.2f kHz", stepKHz).replace("0 kHz", " kHz")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UV-K10 Pro", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { vm.setShowBleSheet(true) }) {
                        Icon(
                            imageVector = if (bleState.isConnected) Icons.Filled.BluetoothConnected else Icons.Filled.BluetoothDisabled,
                            contentDescription = "BLE",
                            tint = if (bleState.isConnected) K10Green else MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Connection Status Card
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (bleState.isConnected) K10Green else Color.Gray))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(bleStateText(bleState), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (bleState.isConnected) "UV-K10 Pro" else stringResource(R.string.radio_tap_connect_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(onClick = { vm.setShowBleSheet(true) }) {
                            Text(if (bleState.isConnected) stringResource(R.string.manage) else stringResource(R.string.connect))
                        }
                    }
                    if (!banner.isNullOrEmpty()) {
                        Text(banner!!, style = MaterialTheme.typography.bodySmall, color = K10Blue)
                    }
                }
            }

            // 2. Dual-VFO Radio Screen Card
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Status badges + refresh
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = (if (settings.dualWatch) K10Green else Color.Gray).copy(alpha = 0.16f)
                        ) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(if (settings.dualWatch) K10Green else Color.Gray))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    if (settings.dualWatch) stringResource(R.string.radio_tdr_on) else stringResource(R.string.radio_tdr_off),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (settings.crossBand) {
                            Spacer(Modifier.width(6.dp))
                            Surface(shape = RoundedCornerShape(50), color = K10Orange.copy(alpha = 0.16f)) {
                                Text(
                                    stringResource(R.string.radio_cross_band),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = K10Orange,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            onClick = { vm.refreshTelemetry(includeVfo = true) },
                            enabled = bleState.isConnected
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                        }
                    }

                    // Battery bar
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.BatteryFull,
                                contentDescription = null,
                                tint = if (batV > 0) (if (batPct > 20) K10Green else K10Orange) else Color.Gray,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.battery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (batV > 0) String.format(Locale.US, "%.2f V (%d%%)", batV, batPct) else "-- V",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.weight(1f))
                            if (bleState.isConnected && batV > 0) {
                                Text(
                                    "N:$noise G:$glitch",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // VFO A & VFO B
                    VfoBandRow("A", !settings.mainVfoB, vfoA, rssiA, vm.sMeterFromDbm(rssiA), stepLabel)
                    VfoBandRow("B", settings.mainVfoB, vfoB, rssiB, vm.sMeterFromDbm(rssiB), stepLabel)

                    HorizontalDivider()

                    // Live RAM Tune bar
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = freqInput,
                            onValueChange = { freqInput = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val mhz = freqInput.toDoubleOrNull()
                                if (mhz != null && mhz in 18.0..1300.0) {
                                    vm.liveTune(mhz, noAck = false)
                                }
                            },
                            enabled = bleState.isConnected && !isBusy
                        ) {
                            Text(stringResource(R.string.tune))
                        }
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val next = max(18.0, currentTune - stepKHz / 1000.0)
                                freqInput = String.format(Locale.US, "%.5f", next)
                                vm.liveTune(next, noAck = true)
                            },
                            enabled = bleState.isConnected && !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("-$stepLabel", maxLines = 1)
                        }

                        Box {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { stepMenuExpanded = true }
                            ) {
                                Text(
                                    stepLabel,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            DropdownMenu(expanded = stepMenuExpanded, onDismissRequest = { stepMenuExpanded = false }) {
                                stepOptions.forEach { s ->
                                    val txt = if (s % 1.0 == 0.0) String.format(Locale.US, "%.0f kHz", s)
                                    else String.format(Locale.US, "%.2f kHz", s).replace("0 kHz", " kHz")
                                    DropdownMenuItem(text = { Text(txt) }, onClick = {
                                        stepKHz = s
                                        stepMenuExpanded = false
                                    })
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val next = min(1300.0, currentTune + stepKHz / 1000.0)
                                freqInput = String.format(Locale.US, "%.5f", next)
                                vm.liveTune(next, noAck = true)
                            },
                            enabled = bleState.isConnected && !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("+$stepLabel", maxLines = 1)
                        }
                    }
                }
            }

            // 3. Receive Audio Card
            AudioCard(vm = vm, onOpenDetail = { showAudioDetail = true })

            // 4. Quick Controls Card
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.radio_quick_controls), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { vm.syncTimeAndLocationToRadio() },
                            enabled = bleState.isConnected,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.radio_sync_time_gps), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { vm.rebootRadio() },
                            enabled = bleState.isConnected,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, tint = K10Red, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.radio_reboot), color = K10Red, maxLines = 1)
                        }
                    }
                }
            }

            // 5. APRS / TNC Summary Card
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.radio_tnc_summary), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val latest = packets.firstOrNull { it.direction != AprsDirection.NET }
                    if (latest != null) {
                        Text("${latest.source} (${latest.type.label})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            latest.tnc2Line,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    } else {
                        Text(
                            stringResource(R.string.radio_tnc_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VfoBandRow(
    bandTag: String,
    isActive: Boolean,
    vfoState: VfoLiveState?,
    rssiDbm: Int?,
    sMeter: Int,
    fallbackStep: String
) {
    val ch = vfoState?.channel
    val isVfo = vfoState?.isVfoMode ?: true
    val freqMHz = ch?.rxFreqMHz?.takeIf { it > 18.0 }
    val modeBadge = if (isVfo) "VFO" else "MR"
    val chTitle = if (ch != null && !isVfo) {
        val num = String.format(Locale.US, "CH-%03d", ch.index + 1)
        if (ch.name.isEmpty()) num else "$num · ${ch.name}"
    } else ""

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = if (isActive) BorderStroke(1.5.dp, K10Blue.copy(alpha = 0.55f)) else null
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (isActive) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = K10Blue, modifier = Modifier.size(14.dp))
                }
                Text(
                    bandTag,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (isActive) K10Blue else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                MiniTag(modeBadge, if (isVfo) K10Purple else K10Teal)
                if (chTitle.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(chTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiniTag(ch?.txPower?.shortLabel ?: "H", K10Orange)
                    MiniTag(ch?.modulation?.label ?: "FM", K10Blue)
                    MiniTag(ch?.bandwidth?.shortLabel ?: "25k", Color.Gray)
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (freqMHz != null) String.format(Locale.US, "%.5f", freqMHz) else "---.-----",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(4.dp))
                Text("MHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        ch?.formattedStep ?: fallbackStep,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (ch != null && (ch.rxCtcssTenths > 0 || ch.txCtcssTenths > 0)) {
                        Text(
                            ch.formattedTone,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    progress = { sMeter / 9f },
                    modifier = Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (sMeter >= 7) K10Green else K10Blue
                )
                Text(
                    text = if (rssiDbm != null) "S$sMeter · $rssiDbm dBm" else "S0 · -- dBm",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun MiniTag(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(4.dp), color = color.copy(alpha = 0.16f)) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = color
        )
    }
}

@Composable
fun AudioCard(vm: RadioViewModel, onOpenDetail: () -> Unit) {
    val wanted by vm.audio.wanted.collectAsState()
    val recordings by vm.audio.recordings.collectAsState()
    val pictures by vm.audio.pictures.collectAsState()
    val liveInfo by vm.audio.liveInfo.collectAsState()

    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = K10Blue)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.audio_receive_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = wanted, onCheckedChange = { vm.toggleAudioStream(it) })
            }
            AudioStatusLine(vm)
            if (liveInfo.isNotEmpty()) {
                Text(
                    "SSTV · $liveInfo",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = K10Purple,
                    fontWeight = FontWeight.SemiBold
                )
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable { onOpenDetail() }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.audio_monitor_record_link), modifier = Modifier.weight(1f))
                val countSummary = if (pictures.isNotEmpty()) {
                    "${stringResource(R.string.audio_rec_count, recordings.size)} · ${stringResource(R.string.audio_sstv_count, pictures.size)}"
                } else {
                    stringResource(R.string.audio_rec_count, recordings.size)
                }
                Text(
                    countSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun AudioStatusLine(vm: RadioViewModel) {
    val state by vm.audio.streamState.collectAsState()
    val isBoosting by vm.audio.isBoosting.collectAsState()
    val status by vm.audio.status.collectAsState()
    val level by vm.audio.level.collectAsState()
    val recSec by vm.audio.recSeconds.collectAsState()
    val boost by vm.audio.boost.collectAsState()
    val hooked by vm.audio.hooked.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (isBoosting) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.audio_boosting), color = K10Orange, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            when (val s = state) {
                AudioStreamState.Off -> Text(stringResource(R.string.off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AudioStreamState.Waiting -> Text(stringResource(R.string.audio_waiting_radio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AudioStreamState.Starting -> Text(stringResource(R.string.audio_starting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                is AudioStreamState.Failed -> Text(s.message, style = MaterialTheme.typography.bodySmall, color = K10Red)
                AudioStreamState.On -> {
                    val open = status?.open == true
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (open) K10Green else Color.Gray))
                        Spacer(Modifier.width(8.dp))
                        if (open && status != null) {
                            Text(
                                "${status!!.modName} ${status!!.mhzText} MHz · ${status!!.dbm} dBm",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            Text(stringResource(R.string.audio_squelch_closed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.weight(1f))
                        if (recSec != null) {
                            Text(
                                "REC ${formatAudioTime(recSec!!)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = K10Red,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    val norm = ((20.0 * log10(max(level.toDouble(), 1e-5)) + 50.0) / 50.0).toFloat().coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { norm },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = if (open) K10Green else Color.Gray
                    )
                    if (!boost && hooked == false) {
                        Text(stringResource(R.string.audio_stock_speed_hint), style = MaterialTheme.typography.labelSmall, color = K10Orange)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioDetailScreen(vm: RadioViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val wanted by vm.audio.wanted.collectAsState()
    val state by vm.audio.streamState.collectAsState()
    val monitor by vm.audio.monitor.collectAsState()
    val record by vm.audio.record.collectAsState()
    val sstv by vm.audio.sstv.collectAsState()
    val boost by vm.audio.boost.collectAsState()
    val isBoosting by vm.audio.isBoosting.collectAsState()
    val hooked by vm.audio.hooked.collectAsState()
    val recordings by vm.audio.recordings.collectAsState()
    val pictures by vm.audio.pictures.collectAsState()
    val liveImage by vm.audio.liveImage.collectAsState()
    val liveInfo by vm.audio.liveInfo.collectAsState()
    val decodingPath by vm.audio.decodingPath.collectAsState()
    val playingPath by vm.audio.playingPath.collectAsState()
    val isPlaying by vm.audio.isPlaying.collectAsState()
    val playTime by vm.audio.playbackTimeSec.collectAsState()
    val playDur by vm.audio.playbackDurationSec.collectAsState()

    var previewFile by remember { mutableStateOf<File?>(null) }
    var decodeStatusMsg by remember { mutableStateOf<String?>(null) }
    val decodeNoneText = stringResource(R.string.audio_sstv_none_found)
    val decodeFoundFmt = stringResource(R.string.audio_sstv_decoded_count)
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.audio_receive_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (recordings.isNotEmpty()) {
                        IconButton(onClick = { vm.audio.deleteAllRecordings() }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete All", tint = K10Red)
                        }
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.audio_receive_title), modifier = Modifier.weight(1f))
                        Switch(checked = wanted, onCheckedChange = { vm.toggleAudioStream(it) })
                    }
                    AudioStatusLine(vm)
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.audio_monitor_speaker), modifier = Modifier.weight(1f))
                        Switch(checked = monitor, onCheckedChange = { vm.audio.setMonitor(it) }, enabled = state == AudioStreamState.On)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.audio_auto_record), modifier = Modifier.weight(1f))
                        Switch(checked = record, onCheckedChange = { vm.audio.setRecord(it) })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.audio_sstv_decode))
                            Text(
                                stringResource(R.string.audio_sstv_decode_sub),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = sstv, onCheckedChange = { vm.audio.setSstv(it) })
                    }
                }
            }

            // Live SSTV progressive preview
            liveImage?.let { bmp ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.audio_sstv_live), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(liveInfo, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = K10Purple)
                        }
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Live SSTV",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / max(1, bmp.height).toFloat()).clip(RoundedCornerShape(8.dp)).background(Color.Black)
                        )
                    }
                }
            }

            // Decoded SSTV gallery
            if (pictures.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${stringResource(R.string.audio_sstv_pictures_section)} (${pictures.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.audio.deleteAllPictures() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete all SSTV", tint = K10Red, modifier = Modifier.size(18.dp))
                    }
                }
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(pictures, key = { it.absolutePath }) { picFile ->
                            val thumb = remember(picFile.absolutePath, picFile.lastModified()) {
                                BitmapFactory.decodeFile(picFile.absolutePath)?.asImageBitmap()
                            }
                            Column(
                                modifier = Modifier.width(140.dp).clickable { previewFile = picFile },
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = picFile.nameWithoutExtension,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().height(105.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)
                                    )
                                }
                                Text(
                                    picFile.nameWithoutExtension.removePrefix("SSTV_"),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Recordings list
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.audio_recordings_section), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                decodeStatusMsg?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = K10Purple)
                }
            }
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (recordings.isEmpty()) {
                        Text(
                            stringResource(R.string.audio_no_recordings),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp)
                        )
                    } else {
                        recordings.forEachIndexed { idx, rec ->
                            val isActive = playingPath == rec.file.absolutePath
                            val isDecoding = decodingPath == rec.file.absolutePath
                            Column {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { vm.audio.togglePlay(rec) }) {
                                        Icon(
                                            if (isActive && isPlaying) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle,
                                            contentDescription = "Play",
                                            tint = K10Blue,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(rec.title, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, maxLines = 1)
                                        Text(
                                            "${dateFmt.format(Date(rec.dateMs))} · ${formatAudioTime(rec.durationSec)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            decodeStatusMsg = null
                                            vm.audio.decodeSstvFromRecording(rec) { count ->
                                                decodeStatusMsg = if (count > 0) String.format(Locale.US, decodeFoundFmt, count) else decodeNoneText
                                            }
                                        },
                                        enabled = decodingPath == null
                                    ) {
                                        if (isDecoding) {
                                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Filled.ImageSearch, contentDescription = stringResource(R.string.audio_sstv_decode_wav), tint = K10Purple, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    IconButton(onClick = {
                                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", rec.file)
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "audio/wav"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, rec.title))
                                    }) {
                                        Icon(Icons.Filled.Share, contentDescription = "Share", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { vm.audio.deleteRecording(rec.file) }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = K10Red, modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (isActive) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(formatAudioTime(playTime), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                        Slider(
                                            value = playTime.toFloat().coerceIn(0f, max(0.1f, playDur.toFloat())),
                                            onValueChange = { vm.audio.seekPlayback(it.toDouble()) },
                                            valueRange = 0f..max(0.1f, playDur.toFloat()),
                                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                                        )
                                        Text(formatAudioTime(playDur), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                        IconButton(onClick = { vm.audio.stopPlaying() }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Filled.Stop, contentDescription = "Stop", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                            if (idx < recordings.lastIndex) HorizontalDivider()
                        }
                    }
                }
            }

            // Bluetooth Module Boost section
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.audio_ble_boost), fontWeight = FontWeight.Medium)
                            val subtitle = when {
                                isBoosting -> stringResource(R.string.audio_boosting) to K10Orange
                                hooked == true -> stringResource(R.string.audio_boost_active) to K10Green
                                hooked == false -> stringResource(R.string.audio_boost_inactive) to K10Orange
                                else -> null
                            }
                            if (subtitle != null) {
                                Text(subtitle.first, style = MaterialTheme.typography.labelSmall, color = subtitle.second)
                            }
                        }
                        Switch(checked = boost, onCheckedChange = { vm.setAudioBoost(it) })
                    }
                    Text(
                        stringResource(R.string.audio_boost_footer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    // Full-screen SSTV image preview dialog
    previewFile?.let { file ->
        val bmp = remember(file.absolutePath) { BitmapFactory.decodeFile(file.absolutePath) }
        Dialog(onDismissRequest = { previewFile = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            file.nameWithoutExtension.removePrefix("SSTV_"),
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        IconButton(onClick = { previewFile = null }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Close")
                        }
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = file.nameWithoutExtension,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / max(1, bmp.height).toFloat()).clip(RoundedCornerShape(8.dp)).background(Color.Black)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, file.name))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.share))
                        }
                        OutlinedButton(
                            onClick = {
                                vm.audio.deletePicture(file)
                                previewFile = null
                            }
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, tint = K10Red, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.delete), color = K10Red)
                        }
                    }
                }
            }
        }
    }
}

private fun formatAudioTime(sec: Double): String {
    val total = sec.toInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}
