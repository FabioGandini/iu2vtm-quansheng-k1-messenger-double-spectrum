package io.github.f0c.k10bleplus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.f0c.k10bleplus.R
import io.github.f0c.k10bleplus.ble.BleConnectionState
import io.github.f0c.k10bleplus.store.RadioViewModel
import io.github.f0c.k10bleplus.ui.theme.K10Blue
import io.github.f0c.k10bleplus.ui.theme.K10Green
import io.github.f0c.k10bleplus.ui.theme.K10Red

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BleConnectSheet(vm: RadioViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val state by vm.ble.state.collectAsState()
    val devices by vm.ble.discoveredDevices.collectAsState()
    val mtu by vm.ble.mtuSize.collectAsState()
    val fw by vm.ble.firmwareVersion.collectAsState()
    val autoReconnect by vm.ble.autoReconnect.collectAsState()
    val showAll by vm.ble.showAllDevices.collectAsState()
    val lastName by vm.ble.lastDeviceName.collectAsState()
    val lastAddr by vm.ble.lastDeviceAddress.collectAsState()
    val txBytes by vm.ble.txBytes.collectAsState()
    val rxBytes by vm.ble.rxBytes.collectAsState()
    val logs by vm.ble.recentLogs.collectAsState()

    val statusColor = when (state) {
        is BleConnectionState.Connected -> K10Green
        is BleConnectionState.Scanning, is BleConnectionState.Connecting -> K10Blue
        is BleConnectionState.Error -> K10Red
        BleConnectionState.Idle -> Color.Gray
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                Text(stringResource(R.string.ble_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state is BleConnectionState.Scanning) {
                    TextButton(onClick = { vm.ble.stopScan() }) { Text(stringResource(R.string.stop)) }
                } else {
                    TextButton(onClick = { vm.ble.startScan() }) { Text(stringResource(R.string.scan)) }
                }
            }

            Spacer(Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Status card
                item {
                    Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(bleStateText(state), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    if (state.isConnected) {
                                        Text(
                                            if (fw.isEmpty()) stringResource(R.string.ble_handshaking)
                                            else "$fw · MTU $mtu B",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (state.isConnected || state is BleConnectionState.Connecting) {
                                    OutlinedButton(onClick = { vm.ble.disconnect() }) {
                                        Text(stringResource(R.string.disconnect), color = K10Red)
                                    }
                                }
                            }
                            if (state.isConnected) {
                                Button(
                                    onClick = onDismiss,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = K10Green)
                                ) {
                                    Text(stringResource(R.string.ble_done_return), color = Color.White)
                                }
                                OutlinedButton(
                                    onClick = { vm.syncTimeAndLocationToRadio() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.ble_resync_rtc_gps))
                                }
                            }
                        }
                    }
                }

                // Auto-reconnect & filter
                item {
                    Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.ble_auto_reconnect), modifier = Modifier.weight(1f))
                                Switch(checked = autoReconnect, onCheckedChange = { vm.ble.setAutoReconnect(it) })
                            }
                            if (lastAddr.isNotEmpty()) {
                                HorizontalDivider()
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.ble_saved_device), style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            lastName.ifEmpty { lastAddr },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!state.isConnected) {
                                        TextButton(onClick = { vm.ble.attemptAutoReconnect() }) {
                                            Text(stringResource(R.string.reconnect))
                                        }
                                    }
                                    TextButton(onClick = { vm.ble.forgetSavedDevice() }) {
                                        Text(stringResource(R.string.forget), color = K10Red)
                                    }
                                }
                            }
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.ble_show_all), modifier = Modifier.weight(1f))
                                Switch(checked = showAll, onCheckedChange = { vm.ble.setShowAllDevices(it) })
                            }
                            Text(
                                stringResource(R.string.ble_uart_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Nearby devices
                item {
                    Text(
                        stringResource(R.string.ble_nearby_devices),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (devices.isEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (state is BleConnectionState.Scanning) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(stringResource(R.string.ble_scanning_hint))
                                } else {
                                    Text(
                                        stringResource(R.string.ble_tap_scan_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(devices, key = { it.address }) { dev ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth().clickable { vm.ble.connect(dev.address) }
                        ) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(dev.name, fontWeight = FontWeight.Medium)
                                    Text(
                                        dev.address,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    "${dev.rssi} dBm",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (dev.rssi > -75) K10Green else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                if (txBytes > 0 || rxBytes > 0) {
                    item {
                        Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp) {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("TX: $txBytes B", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                Text("RX: $rxBytes B", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }

                if (logs.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                logs.takeLast(6).reversed().forEach { line ->
                                    Text(
                                        line,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun bleStateText(state: BleConnectionState): String = when (state) {
    BleConnectionState.Idle -> stringResource(R.string.ble_idle)
    BleConnectionState.Scanning -> stringResource(R.string.ble_scanning)
    is BleConnectionState.Connecting -> stringResource(R.string.ble_connecting, state.name)
    is BleConnectionState.Connected -> stringResource(R.string.ble_connected, state.name)
    is BleConnectionState.Error -> state.message
}
