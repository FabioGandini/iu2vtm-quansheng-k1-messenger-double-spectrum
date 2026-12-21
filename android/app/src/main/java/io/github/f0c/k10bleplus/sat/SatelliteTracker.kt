package io.github.f0c.k10bleplus.sat

import android.content.Context
import io.github.f0c.k10bleplus.protocol.K10Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Automatic satellite pass watcher, Doppler scheduler, AMSAT status filter, and pass quality rater.
 * Ported directly from iOS SatelliteTracker.swift.
 */
class SatelliteTracker(
    context: Context,
    private val isConnected: () -> Boolean,
    private val isBusy: () -> Boolean,
    private val getObserver: () -> Pair<Double, Double>,
    private val getAudioPrefs: () -> Triple<Boolean, Boolean, Boolean>, // wanted, record, sstv
    private val applyAudioPrefs: (wanted: Boolean, record: Boolean, sstv: Boolean) -> Unit,
    private val setAudioSatellite: (name: String?, freq10Hz: Long) -> Unit,
    private val onLiveTune: (rxMHz: Double, txMHz: Double?, txToneHz: Double?, noAck: Boolean, squelch: Int?) -> Unit,
    private val onSendSatPage: (ByteArray) -> Unit,
    private val onReloadConfig: suspend () -> Unit,
    private val onRecomputePasses: () -> Unit
) {
    enum class CapturePhase { ARMED, ACTIVE }

    data class Capture(
        val sat: AmateurSatellite,
        val aosMs: Long,
        val losMs: Long,
        val maxElDeg: Double,
        val phase: CapturePhase = CapturePhase.ARMED
    ) {
        val startMs: Long get() = aosMs - 30_000L
        val endMs: Long get() = losMs + 30_000L
    }

    private val prefs = context.getSharedPreferences("k10_sat_tracker", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _amsat = MutableStateFlow<List<AmsatStatus.Row>>(emptyList())
    val amsat: StateFlow<List<AmsatStatus.Row>> = _amsat.asStateFlow()

    private val _quality = MutableStateFlow<Map<String, PassQuality>>(emptyMap())
    val quality: StateFlow<Map<String, PassQuality>> = _quality.asStateFlow()

    private val _tracking = MutableStateFlow(false)
    val tracking: StateFlow<Boolean> = _tracking.asStateFlow()

    private val _capture = MutableStateFlow<Capture?>(null)
    val capture: StateFlow<Capture?> = _capture.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _onlyRunning = MutableStateFlow(prefs.getBoolean("only_running", true))
    val onlyRunning: StateFlow<Boolean> = _onlyRunning.asStateFlow()

    private var target: AmateurSatellite? = null
    private var lastTuneRxHz: Long = 0L
    private var lastTuneTxHz: Long = 0L
    private var lastTuneAtMs: Long = 0L
    private var passesAtMs: Long = System.currentTimeMillis()
    private var beforePrefs = Triple(false, true, true)
    private var needsRestore = false
    private var tickerJob: Job? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        tickerJob = scope.launch {
            while (isActive) {
                tick()
                delay(1000L)
            }
        }
    }

    fun setOnlyRunning(enabled: Boolean) {
        _onlyRunning.value = enabled
        prefs.edit().putBoolean("only_running", enabled).apply()
        onRecomputePasses()
    }

    suspend fun refreshAmsatStatus() {
        val rows = AmsatStatus.fetchLive()
        if (rows.isNotEmpty()) {
            _amsat.value = rows
        }
    }

    fun amsatRows(noradId: Int): List<AmsatStatus.Row> =
        _amsat.value.filter { it.norad == noradId }
            .sortedWith(compareByDescending<AmsatStatus.Row> { it.state.rank }.thenByDescending { it.atMs ?: 0L })

    fun isListed(noradId: Int): Boolean {
        if (!_onlyRunning.value) return true
        val rows = amsatRows(noradId)
        return rows.isEmpty() || rows.any { it.state.running }
    }

    fun ratePasses(passes: List<SatellitePass>) {
        passesAtMs = System.currentTimeMillis()
        val (lat, lon) = getObserver()
        scope.launch(Dispatchers.Default) {
            val map = HashMap<String, PassQuality>(passes.size)
            for (p in passes) {
                map[p.id] = PassQuality.rate(p, lat, lon)
            }
            _quality.value = map
        }
    }

    fun setTarget(sat: AmateurSatellite) {
        if (_capture.value?.phase == CapturePhase.ACTIVE || target == sat) return
        target = sat
        lastTuneRxHz = 0L
        lastTuneTxHz = 0L
        lastTuneAtMs = 0L
        _notice.value = null
    }

    fun setTracking(on: Boolean, activePass: SatellitePass? = null) {
        if (_capture.value?.phase == CapturePhase.ACTIVE) return
        _tracking.value = on
        lastTuneRxHz = 0L
        lastTuneTxHz = 0L
        lastTuneAtMs = 0L
        if (on) {
            tune(noAck = false)
            if (activePass != null) sendPage(activePass)
        }
    }

    fun sendPage(pass: SatellitePass) {
        if (!isConnected()) return
        val sat = pass.satellite
        val (lat, lon) = getObserver()
        val span = (pass.losMs - pass.aosMs).toDouble()
        val pts = ArrayList<K10Protocol.SatTrackPoint>(24)
        for (i in 0 until 24) {
            val t = pass.aosMs + (span * i / 23.0).roundToLong()
            val la = SatelliteEngine.lookAngle(sat, t, lat, lon) ?: continue
            val r = max(0.0, min(120.0, (90.0 - la.elevationDeg) * 120.0 / 90.0))
            val azRad = la.azimuthDeg * PI / 180.0
            val east = (r * sin(azRad)).roundToInt().coerceIn(-127, 127).toByte()
            val north = (r * cos(azRad)).roundToInt().coerceIn(-127, 127).toByte()
            val km = la.rangeKm.roundToInt().coerceIn(0, 65535)
            pts.add(K10Protocol.SatTrackPoint(east, north, km))
        }
        val m = sat.mode.uppercase(Locale.US)
        var flags = 0
        if (m.contains("APRS")) flags = flags or 2
        if (sat.isReceiveOnly) flags = flags or 4
        if (m.contains("USB") || m.contains("SSB") || m.contains("CW") || m.contains("LIN")) flags = flags or 8
        val frame = K10Protocol.makeSatPage(
            flags = flags,
            aosMs = pass.aosMs,
            losMs = pass.losMs,
            down10Hz = (sat.downlinkMHz * 100_000.0).roundToLong(),
            up10Hz = if (sat.isReceiveOnly) 0L else (sat.uplinkMHz * 100_000.0).roundToLong(),
            name = sat.shortName,
            points = pts
        )
        onSendSatPage(frame)
    }

    fun tune(noAck: Boolean) {
        val sat = target ?: return
        val (lat, lon) = getObserver()
        val la = SatelliteEngine.lookAngle(sat, System.currentTimeMillis(), lat, lon) ?: return
        val rx = la.dopplerDownlinkMHz(sat.downlinkMHz)
        val tx = if (sat.isReceiveOnly) null else la.dopplerUplinkMHz(sat.uplinkMHz)
        lastTuneRxHz = (rx * 1_000_000.0).roundToLong()
        lastTuneTxHz = ((tx ?: 0.0) * 1_000_000.0).roundToLong()
        lastTuneAtMs = System.currentTimeMillis()
        val openSquelch = _capture.value?.phase == CapturePhase.ACTIVE
        if (openSquelch) needsRestore = true
        val txPart = tx?.let { String.format(Locale.US, " / TX %.5f", it) } ?: ""
        _notice.value = "${timeFmt.format(Date())}  RX ${String.format(Locale.US, "%.5f", rx)}$txPart MHz"
        onLiveTune(
            rx,
            tx,
            if (sat.isReceiveOnly) 0.0 else (sat.toneHz ?: 0.0),
            noAck,
            if (openSquelch) 0 else null
        )
    }

    /**
     * Arm automatic satellite pass watch & recording (identical to iOS SatelliteTracker.arm).
     * Enables BLE audio + recording (+ SSTV if SSTV sat), sends 0x07D4 pass page, and waits for AOS - 30s.
     */
    fun arm(pass: SatellitePass, sat: AmateurSatellite = pass.satellite) {
        if (pass.losMs <= System.currentTimeMillis()) return
        if (_capture.value == null) {
            beforePrefs = getAudioPrefs()
        }
        _capture.value = Capture(sat, pass.aosMs, pass.losMs, pass.maxElevationDeg, CapturePhase.ARMED)
        sendPage(pass)
        applyAudioPrefs(true, true, if (sat.isSstv) true else beforePrefs.third)
        tick()
    }

    fun disarm() {
        val c = _capture.value ?: return
        _capture.value = null
        setAudioSatellite(null, 0L)
        applyAudioPrefs(beforePrefs.first, beforePrefs.second, beforePrefs.third)
        if (c.phase == CapturePhase.ACTIVE) {
            _tracking.value = false
            restore()
        }
    }

    private fun restore() {
        if (!needsRestore || !isConnected()) return
        needsRestore = false
        scope.launch {
            try {
                onReloadConfig()
            } catch (_: Exception) {
                needsRestore = true
            }
        }
    }

    fun tick() {
        val now = System.currentTimeMillis()
        val c = _capture.value
        if (c != null) {
            if (now >= c.endMs) {
                disarm()
            } else if (c.phase == CapturePhase.ARMED && now >= c.startMs && isConnected()) {
                _capture.value = c.copy(phase = CapturePhase.ACTIVE)
                target = c.sat
                setAudioSatellite(c.sat.shortName, (c.sat.downlinkMHz * 100_000.0).roundToLong())
                _tracking.value = true
                lastTuneRxHz = 0L
                lastTuneTxHz = 0L
                lastTuneAtMs = 0L
            }
        }
        if (needsRestore && _capture.value?.phase != CapturePhase.ACTIVE) {
            restore()
        }
        if (now - passesAtMs > 1_800_000L) {
            passesAtMs = now
            onRecomputePasses()
        }

        if (!_tracking.value || !isConnected() || isBusy() || now - lastTuneAtMs < 2000L) return
        val sat = target ?: return
        val (lat, lon) = getObserver()
        val la = SatelliteEngine.lookAngle(sat, now, lat, lon) ?: return
        if (la.elevationDeg <= -3.0) return

        val rxHz = (la.dopplerDownlinkMHz(sat.downlinkMHz) * 1_000_000.0).roundToLong()
        val txHz = if (sat.isReceiveOnly) 0L else (la.dopplerUplinkMHz(sat.uplinkMHz) * 1_000_000.0).roundToLong()
        val stepHz = if (sat.isReceiveOnly) 500L else 250L
        if (lastTuneRxHz == 0L || abs(rxHz - lastTuneRxHz) >= stepHz || abs(txHz - lastTuneTxHz) >= stepHz) {
            tune(noAck = lastTuneRxHz != 0L)
        }
    }

    fun close() {
        tickerJob?.cancel()
        tickerJob = null
    }
}
