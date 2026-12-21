package io.github.f0c.k10bleplus.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.f0c.k10bleplus.R
import io.github.f0c.k10bleplus.store.RadioViewModel

@Composable
fun MainScreen(vm: RadioViewModel) {
    // 5 bottom tabs matching K10 BLE Plus: Map, Satellites, Radio (default), Channels, Settings
    var selectedTab by rememberSaveable { mutableIntStateOf(2) }
    val showBleSheet by vm.showBleSheet.collectAsState()

    val tabs = listOf(
        Triple(0, stringResource(R.string.tab_map), Icons.Filled.Map),
        Triple(1, stringResource(R.string.tab_satellites), Icons.Filled.SatelliteAlt),
        Triple(2, stringResource(R.string.tab_radio), Icons.Filled.Radio),
        Triple(3, stringResource(R.string.tab_channels), Icons.Filled.FormatListBulleted),
        Triple(4, stringResource(R.string.tab_settings), Icons.Filled.Settings)
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { (idx, label, icon) ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, maxLines = 1) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> MapAprsScreen(vm = vm)
                1 -> SatelliteScreen(vm = vm)
                2 -> RadioHomeScreen(vm = vm)
                3 -> ChannelsScreen(vm = vm)
                4 -> SettingsScreen(vm = vm)
            }
        }
    }

    if (showBleSheet) {
        BleConnectSheet(
            vm = vm,
            onDismiss = {
                vm.ble.stopScan()
                vm.setShowBleSheet(false)
            }
        )
    }
}
