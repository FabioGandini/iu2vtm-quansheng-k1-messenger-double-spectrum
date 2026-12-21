package io.github.f0c.k10bleplus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.f0c.k10bleplus.R
import io.github.f0c.k10bleplus.sat.AmsatStatus
import io.github.f0c.k10bleplus.sat.PassQuality
import io.github.f0c.k10bleplus.sat.SatelliteEngine
import io.github.f0c.k10bleplus.sat.SatellitePass
import io.github.f0c.k10bleplus.sat.SatelliteTracker
import io.github.f0c.k10bleplus.sat.SkyPoint
import io.github.f0c.k10bleplus.store.RadioViewModel
import io.github.f0c.k10bleplus.ui.theme.K10Blue
import io.github.f0c.k10bleplus.ui.theme.K10Green
import io.github.f0c.k10bleplus.ui.theme.K10Orange
import io.github.f0c.k10bleplus.ui.theme.K10Purple
import io.github.f0c.k10bleplus.ui.theme.K10Red
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SatelliteScreen(vm: RadioViewModel) {
    var selectedPass by remember { mutableStateOf<SatellitePass?>(null) }
    var showFilterDialog by remember { mutableStateOf(false) }

    selectedPass?.let { pass ->
        SatellitePassDetailScreen(vm = vm, pass = pass, onBack = { selectedPass = null })
        return
    }

    val passes by vm.upcomingPasses.collectAsState()
    val tleUpdating by vm.tleUpdating.collectAsState()
    val hours by vm.satForecastHours.collectAsState()
    val minEl by vm.satMinElevationDeg.collectAsState()
    val satellites by vm.satellites.collectAsState()
    val onlyRunning by vm.tracker.onlyRunning.collectAsState()
    val qualityMap by vm.tracker.quality.collectAsState()
    val capture by vm.tracker.capture.collectAsState()
    val notice by vm.tracker.notice.collectAsState()
    val amsatAll by vm.tracker.amsat.collectAsState()

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(capture != null) {
        while (capture != null) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    val hmFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_satellites), fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { showFilterDialog = true }) {
                        Icon(Icons.Filled.FilterList, contentDescription = "Filter")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refreshSatelliteTles() }, enabled = !tleUpdating) {
                        if (tleUpdating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.Refresh, contentDescription = "Update TLE")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Active / Armed automatic pass capture banner
            capture?.let { cap ->
                val isRecording = cap.phase == SatelliteTracker.CapturePhase.ACTIVE
                val remSec = max(0L, ((if (isRecording) cap.endMs else cap.startMs) - nowMs) / 1000L)
                val badgeColor = if (isRecording) K10Red else K10Orange
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = badgeColor.copy(alpha = 0.14f)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (isRecording) Icons.Filled.FiberManualRecord else Icons.Filled.Schedule,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (isRecording) {
                                    stringResource(R.string.sat_watch_recording, cap.sat.shortName)
                                } else {
                                    stringResource(R.string.sat_watch_armed, cap.sat.shortName, formatCountdown(remSec))
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor
                            )
                            if (!notice.isNullOrEmpty()) {
                                Text(notice!!, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                        TextButton(onClick = { vm.tracker.disarm() }) {
                            Text(stringResource(R.string.sat_watch_cancel), color = K10Red)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.sat_upcoming_header, hours, minEl.toInt()),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = onlyRunning,
                    onClick = { vm.tracker.setOnlyRunning(!onlyRunning) },
                    label = { Text(stringResource(R.string.sat_amsat_running_only), style = MaterialTheme.typography.labelSmall) }
                )
            }

            if (passes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.sat_no_passes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(passes.take(60), key = { it.id }) { pass ->
                        val modes = satellites.filter { it.noradId == pass.satellite.noradId }
                            .map { if (it.isSstv) "SSTV" else if (it.mode.contains("APRS", true)) "APRS" else "FM" }
                            .distinct().joinToString(" · ")
                        val q = qualityMap[pass.id]
                        val amsatState = remember(amsatAll, pass.satellite.noradId) {
                            vm.tracker.amsatRows(pass.satellite.noradId).firstOrNull()?.state
                        }
                        val isWatched = capture != null &&
                            capture!!.sat.noradId == pass.satellite.noradId &&
                            kotlin.math.abs(capture!!.aosMs - pass.aosMs) < 120_000L

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedPass = pass }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (amsatState != null) {
                                        val dotColor = when (amsatState) {
                                            AmsatStatus.State.ACTIVE -> K10Green
                                            AmsatStatus.State.TELEMETRY -> K10Blue
                                            AmsatStatus.State.CREW -> K10Purple
                                            AmsatStatus.State.CONFLICT -> K10Orange
                                            AmsatStatus.State.INACTIVE -> K10Red
                                        }
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                                    }
                                    Text(pass.satellite.satelliteName, fontWeight = FontWeight.SemiBold)
                                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
                                        Text(modes, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (isWatched) {
                                        val wc = if (capture?.phase == SatelliteTracker.CapturePhase.ACTIVE) K10Red else K10Orange
                                        Surface(shape = RoundedCornerShape(50), color = wc.copy(alpha = 0.2f)) {
                                            Text(
                                                if (capture?.phase == SatelliteTracker.CapturePhase.ACTIVE) "REC" else "ARMED",
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = wc,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    } else if (pass.isActiveNow) {
                                        Surface(shape = RoundedCornerShape(50), color = K10Green.copy(alpha = 0.2f)) {
                                            Text("ACTIVE", modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = K10Green, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                Text(
                                    "${timeFmt.format(Date(pass.aosMs))} → ${hmFmt.format(Date(pass.losMs))} (${pass.durationSec / 60}m${String.format(Locale.US, "%02d", pass.durationSec % 60)}s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    String.format(Locale.US, "Max %.0f°", pass.maxElevationDeg),
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (pass.maxElevationDeg >= 40) K10Green else K10Blue
                                )
                                if (q != null) {
                                    val qColor = when (q.grade) {
                                        PassQuality.Grade.EXCELLENT -> K10Green
                                        PassQuality.Grade.GOOD -> K10Blue
                                        PassQuality.Grade.FAIR -> K10Orange
                                        PassQuality.Grade.POOR -> Color.Gray
                                    }
                                    Text(
                                        q.grade.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = qColor
                                    )
                                } else {
                                    Text(
                                        String.format(Locale.US, "AOS %.0f°", pass.aosAzimuthDeg),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        var tmpHours by remember { mutableStateOf(hours) }
        var tmpEl by remember { mutableStateOf(minEl) }
        var tmpRunning by remember { mutableStateOf(onlyRunning) }
        AlertDialog(
            onDismissRequest = { showFilterDialog = false },
            title = { Text(stringResource(R.string.sat_filter_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.sat_forecast_window))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(12, 24, 48, 72).forEach { h ->
                            FilterChip(selected = tmpHours == h, onClick = { tmpHours = h }, label = { Text("${h}h") })
                        }
                    }
                    Text(stringResource(R.string.sat_min_el))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5.0, 10.0, 20.0, 30.0).forEach { e ->
                            FilterChip(selected = tmpEl == e, onClick = { tmpEl = e }, label = { Text("${e.toInt()}°") })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.sat_amsat_running_only), modifier = Modifier.weight(1f))
                        Switch(checked = tmpRunning, onCheckedChange = { tmpRunning = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (tmpRunning != onlyRunning) vm.tracker.setOnlyRunning(tmpRunning)
                    vm.setSatFilter(tmpHours, tmpEl)
                    showFilterDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showFilterDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SatellitePassDetailScreen(vm: RadioViewModel, pass: SatellitePass, onBack: () -> Unit) {
    val satellites by vm.satellites.collectAsState()
    val phoneLat by vm.phoneLat.collectAsState()
    val phoneLon by vm.phoneLon.collectAsState()
    val bleState by vm.ble.state.collectAsState()
    val tracking by vm.tracker.tracking.collectAsState()
    val capture by vm.tracker.capture.collectAsState()
    val notice by vm.tracker.notice.collectAsState()

    val channelsForSat = remember(satellites, pass) {
        satellites.filter { it.noradId == pass.satellite.noradId }.ifEmpty { listOf(pass.satellite) }
    }
    var selectedSat by remember(channelsForSat) { mutableStateOf(channelsForSat.first()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(selectedSat) {
        vm.tracker.setTarget(selectedSat)
    }

    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val look = SatelliteEngine.lookAngle(selectedSat, nowMs, phoneLat, phoneLon)
    val isThisWatched = capture != null &&
        capture!!.sat.noradId == pass.satellite.noradId &&
        kotlin.math.abs(capture!!.aosMs - pass.aosMs) < 120_000L

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pass.satellite.satelliteName) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (capture?.phase != SatelliteTracker.CapturePhase.ACTIVE) {
                            vm.tracker.setTracking(false)
                        }
                        onBack()
                    }) {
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (channelsForSat.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    channelsForSat.forEach { ch ->
                        FilterChip(
                            selected = selectedSat.id == ch.id,
                            onClick = { selectedSat = ch },
                            label = { Text(ch.channelLabel, maxLines = 1) }
                        )
                    }
                }
            }

            // Polar Skyplot
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PolarSkyplot(
                        currentAz = look?.azimuthDeg ?: 0.0,
                        currentEl = look?.elevationDeg ?: -10.0,
                        track = pass.trackPoints
                    )

                    if (look != null) {
                        val dl = look.dopplerDownlinkMHz(selectedSat.downlinkMHz)
                        val ul = if (selectedSat.isReceiveOnly) 0.0 else look.dopplerUplinkMHz(selectedSat.uplinkMHz)

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                String.format(Locale.US, "AZ %.1f° · EL %.1f°", look.azimuthDeg, look.elevationDeg),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                String.format(Locale.US, "%.0f km", look.rangeKm),
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                String.format(Locale.US, "RX %.5f MHz", dl),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = K10Blue
                            )
                            if (selectedSat.isReceiveOnly) {
                                Text("RX Only", color = K10Purple, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text(
                                    String.format(Locale.US, "TX %.5f MHz", ul),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = K10Orange
                                )
                            }
                        }
                    }
                }
            }

            // Automatic Pass Watch & Record Card (iOS SatelliteTracker parity)
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.sat_watch_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.sat_watch_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!notice.isNullOrEmpty()) {
                        Text(notice!!, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = K10Blue)
                    }
                    if (isThisWatched) {
                        val isRec = capture?.phase == SatelliteTracker.CapturePhase.ACTIVE
                        val remSec = max(0L, ((if (isRec) capture!!.endMs else capture!!.startMs) - nowMs) / 1000L)
                        Text(
                            if (isRec) stringResource(R.string.sat_watch_recording, selectedSat.shortName)
                            else stringResource(R.string.sat_watch_armed, selectedSat.shortName, formatCountdown(remSec)),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isRec) K10Red else K10Orange
                        )
                        Button(
                            onClick = { vm.tracker.disarm() },
                            colors = ButtonDefaults.buttonColors(containerColor = K10Red),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sat_watch_cancel))
                        }
                    } else {
                        Button(
                            onClick = { vm.tracker.arm(pass, selectedSat) },
                            enabled = bleState.isConnected && pass.losMs > nowMs,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.FiberManualRecord, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sat_watch_arm_btn))
                        }
                    }
                }
            }

            // Live Doppler & Radio Screen Control Card
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.sat_auto_doppler), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.sat_auto_doppler_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = tracking,
                            onCheckedChange = { vm.tracker.setTracking(it, pass) },
                            enabled = bleState.isConnected && capture?.phase != SatelliteTracker.CapturePhase.ACTIVE
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.tracker.tune(noAck = false) },
                            enabled = bleState.isConnected && look != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.sat_tune_now), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { vm.tracker.sendPage(pass) },
                            enabled = bleState.isConnected,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.sat_push_page), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun formatCountdown(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(Locale.US, "%dh%02dm", h, m)
    else String.format(Locale.US, "%d:%02d", m, s)
}

@Composable
private fun PolarSkyplot(currentAz: Double, currentEl: Double, track: List<SkyPoint>) {
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = min(size.width, size.height) / 2f - 20f

            fun project(az: Double, el: Double): Offset {
                val r = radius * ((90.0 - el.coerceIn(0.0, 90.0)) / 90.0).toFloat()
                val rad = (az - 90.0) * PI / 180.0
                return Offset(center.x + r * cos(rad).toFloat(), center.y + r * sin(rad).toFloat())
            }

            listOf(1f, 2f / 3f, 1f / 3f).forEach { f ->
                drawCircle(Color.Gray.copy(alpha = 0.35f), radius * f, center, style = Stroke(width = 2f))
            }
            drawLine(Color.Gray.copy(alpha = 0.25f), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), strokeWidth = 2f)
            drawLine(Color.Gray.copy(alpha = 0.25f), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), strokeWidth = 2f)

            if (track.size > 1) {
                val path = Path()
                track.forEachIndexed { idx, pt ->
                    val o = project(pt.azDeg, pt.elDeg)
                    if (idx == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                }
                drawPath(path, color = K10Blue.copy(alpha = 0.85f), style = Stroke(width = 5f))
                drawCircle(K10Green, 8f, project(track.first().azDeg, track.first().elDeg))
                drawCircle(K10Red, 8f, project(track.last().azDeg, track.last().elDeg))
            }

            if (currentEl >= 0.0) {
                val p = project(currentAz, currentEl)
                drawCircle(K10Orange.copy(alpha = 0.3f), 18f, p)
                drawCircle(K10Orange, 10f, p)
            }
        }
        Text("N", color = K10Red, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopCenter))
        Text("S", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.BottomCenter))
        Text("W", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterStart))
        Text("E", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterEnd))
    }
}
