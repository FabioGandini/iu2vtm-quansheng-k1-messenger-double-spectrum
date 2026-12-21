package io.github.f0c.k10bleplus.store

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.f0c.k10bleplus.aprs.AprsIsClient
import io.github.f0c.k10bleplus.audio.ActiveSatelliteTag
import io.github.f0c.k10bleplus.audio.AudioStreamState
import io.github.f0c.k10bleplus.audio.K10AudioEngine
import io.github.f0c.k10bleplus.ble.K10BleManager
import io.github.f0c.k10bleplus.protocol.AprsDirection
import io.github.f0c.k10bleplus.protocol.AprsPacket
import io.github.f0c.k10bleplus.protocol.Ax25Aprs
import io.github.f0c.k10bleplus.protocol.K10AprsConfig
import io.github.f0c.k10bleplus.protocol.K10Channel
import io.github.f0c.k10bleplus.protocol.K10MemoryMap
import io.github.f0c.k10bleplus.protocol.K10StockSettings
import io.github.f0c.k10bleplus.protocol.readU16LE
import io.github.f0c.k10bleplus.protocol.readU32LE
import io.github.f0c.k10bleplus.sat.AmateurSatellite
import io.github.f0c.k10bleplus.sat.SatelliteEngine
import io.github.f0c.k10bleplus.sat.SatellitePass
import io.github.f0c.k10bleplus.sat.SatelliteTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class VfoLiveState(
    val isVfoMode: Boolean = true,
    val channel: K10Channel? = null
)

enum class SettingsSource { DEFAULTS, RADIO, FILE }

class RadioViewModel(application: Application) : AndroidViewModel(application) {
    val ble = K10BleManager(application)
    val audio = K10AudioEngine(application)
    val aprsIs = AprsIsClient()

    private val prefs = application.getSharedPreferences("k10_store_prefs", Context.MODE_PRIVATE)
    private val tlePrefs = application.getSharedPreferences("k10_tle_cache", Context.MODE_PRIVATE)

    // UI state
    private val _showBleSheet = MutableStateFlow(false)
    val showBleSheet: StateFlow<Boolean> = _showBleSheet.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    // Radio live telemetry
    private val _vfoA = MutableStateFlow<VfoLiveState?>(null)
    val vfoA: StateFlow<VfoLiveState?> = _vfoA.asStateFlow()

    private val _vfoB = MutableStateFlow<VfoLiveState?>(null)
    val vfoB: StateFlow<VfoLiveState?> = _vfoB.asStateFlow()

    private val _rssiDbmA = MutableStateFlow<Int?>(null)
    val rssiDbmA: StateFlow<Int?> = _rssiDbmA.asStateFlow()

    private val _rssiDbmB = MutableStateFlow<Int?>(null)
    val rssiDbmB: StateFlow<Int?> = _rssiDbmB.asStateFlow()

    private val _noiseLevel = MutableStateFlow(0)
    val noiseLevel: StateFlow<Int> = _noiseLevel.asStateFlow()

    private val _glitchLevel = MutableStateFlow(0)
    val glitchLevel: StateFlow<Int> = _glitchLevel.asStateFlow()

    private val _batteryVoltage = MutableStateFlow(0.0)
    val batteryVoltage: StateFlow<Double> = _batteryVoltage.asStateFlow()

    private val _batteryPercent = MutableStateFlow(0)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _currentTuneMHz = MutableStateFlow(144.64000)
    val currentTuneMHz: StateFlow<Double> = _currentTuneMHz.asStateFlow()

    // Channels & Settings
    private val _channels = MutableStateFlow<List<K10Channel>>(emptyList())
    val channels: StateFlow<List<K10Channel>> = _channels.asStateFlow()

    private val _channelScanLimit = MutableStateFlow(128)
    val channelScanLimit: StateFlow<Int> = _channelScanLimit.asStateFlow()

    private val _stockSettings = MutableStateFlow(K10StockSettings())
    val stockSettings: StateFlow<K10StockSettings> = _stockSettings.asStateFlow()

    private val _settingsSource = MutableStateFlow(SettingsSource.DEFAULTS)
    val settingsSource: StateFlow<SettingsSource> = _settingsSource.asStateFlow()

    private val _settingsDirty = MutableStateFlow(false)
    val settingsDirty: StateFlow<Boolean> = _settingsDirty.asStateFlow()

    // APRS
    private val _aprsConfig = MutableStateFlow(K10AprsConfig())
    val aprsConfig: StateFlow<K10AprsConfig> = _aprsConfig.asStateFlow()

    private val _packets = MutableStateFlow<List<AprsPacket>>(emptyList())
    val packets: StateFlow<List<AprsPacket>> = _packets.asStateFlow()

    private val _isStations = MutableStateFlow<Map<String, AprsPacket>>(emptyMap())
    val isStations: StateFlow<Map<String, AprsPacket>> = _isStations.asStateFlow()

    private val _tncRxCount = MutableStateFlow(0)
    val tncRxCount: StateFlow<Int> = _tncRxCount.asStateFlow()

    private val _tncTxCount = MutableStateFlow(0)
    val tncTxCount: StateFlow<Int> = _tncTxCount.asStateFlow()

    private val _igateEnabled = MutableStateFlow(prefs.getBoolean("igate_enabled", false))
    val igateEnabled: StateFlow<Boolean> = _igateEnabled.asStateFlow()

    private val _igateCallsign = MutableStateFlow(prefs.getString("igate_call", "") ?: "")
    val igateCallsign: StateFlow<String> = _igateCallsign.asStateFlow()

    private val _igateServer = MutableStateFlow(prefs.getString("igate_server", "auto") ?: "auto")
    val igateServer: StateFlow<String> = _igateServer.asStateFlow()

    private val _aprsIsRadiusKm = MutableStateFlow(prefs.getInt("aprs_radius_km", 150))
    val aprsIsRadiusKm: StateFlow<Int> = _aprsIsRadiusKm.asStateFlow()

    private val _mapMaxAgeMinutes = MutableStateFlow(prefs.getInt("map_max_age_min", 180))
    val mapMaxAgeMinutes: StateFlow<Int> = _mapMaxAgeMinutes.asStateFlow()

    // Satellites
    private val _satellites = MutableStateFlow(SatelliteEngine.defaultCatalog)
    val satellites: StateFlow<List<AmateurSatellite>> = _satellites.asStateFlow()

    private val _upcomingPasses = MutableStateFlow<List<SatellitePass>>(emptyList())
    val upcomingPasses: StateFlow<List<SatellitePass>> = _upcomingPasses.asStateFlow()

    private val _tleUpdating = MutableStateFlow(false)
    val tleUpdating: StateFlow<Boolean> = _tleUpdating.asStateFlow()

    private val _satForecastHours = MutableStateFlow(24)
    val satForecastHours: StateFlow<Int> = _satForecastHours.asStateFlow()

    private val _satMinElevationDeg = MutableStateFlow(10.0)
    val satMinElevationDeg: StateFlow<Double> = _satMinElevationDeg.asStateFlow()

    private val _dopplerTracking = MutableStateFlow(false)
    val dopplerTracking: StateFlow<Boolean> = _dopplerTracking.asStateFlow()

    // Calibration & Logs
    private val _calibrationBackup = MutableStateFlow<ByteArray?>(null)
    val calibrationBackup: StateFlow<ByteArray?> = _calibrationBackup.asStateFlow()

    private val _calibrationSha256 = MutableStateFlow("")
    val calibrationSha256: StateFlow<String> = _calibrationSha256.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    // Phone location (default Shanghai if no GPS fix yet)
    private val _phoneLat = MutableStateFlow(31.2304)
    val phoneLat: StateFlow<Double> = _phoneLat.asStateFlow()

    private val _phoneLon = MutableStateFlow(121.4737)
    val phoneLon: StateFlow<Double> = _phoneLon.asStateFlow()

    private val _phoneAlt = MutableStateFlow(20.0)
    val phoneAlt: StateFlow<Double> = _phoneAlt.asStateFlow()

    private var pollingJob: Job? = null
    private var dopplerJob: Job? = null
    private var boostAttemptedThisSession = false
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    val tracker = SatelliteTracker(
        context = application,
        isConnected = { ble.state.value.isConnected },
        isBusy = { _isBusy.value },
        getObserver = { _phoneLat.value to _phoneLon.value },
        getAudioPrefs = { Triple(audio.wanted.value, audio.record.value, audio.sstv.value) },
        applyAudioPrefs = { want, rec, sstv ->
            audio.setRecord(rec)
            audio.setSstv(sstv)
            if (want != audio.wanted.value) toggleAudioStream(want)
        },
        setAudioSatellite = { name, freq10Hz ->
            audio.activeSatellite = if (name != null) ActiveSatelliteTag(name, freq10Hz) else null
        },
        onLiveTune = { rx, tx, tone, noAck, sq ->
            liveTune(rx, tx, tone, noAck = noAck, squelch = sq)
        },
        onSendSatPage = { frame ->
            viewModelScope.launch {
                try { ble.sendSatPage(frame) } catch (_: Exception) {}
            }
        },
        onReloadConfig = { ble.reloadConfig() },
        onRecomputePasses = { recomputePasses() }
    )

    init {
        ble.onLog = { appendLog(it) }
        ble.onAudioStatus = { audio.onStatusPacket(it) }
        ble.onAdpcmFrame = { body, ts -> audio.onAdpcmFrame(body, ts) }
        ble.onAudioFrame = { data, ts -> audio.onLegacy12BitFrame(data, ts) }
        audio.onStatusCallback = { viewModelScope.launch { tracker.tick() } }
        ble.onAprsFrameReceived = { ax25 ->
            val pkt = Ax25Aprs.decodeAX25(ax25, AprsDirection.RX)
            if (pkt != null) {
                _tncRxCount.value += 1
                addPacket(pkt)
                if (_igateEnabled.value) {
                    aprsIs.gateRfPacket(pkt.tnc2Line, effectiveIgateCallsign())
                }
            }
        }
        ble.onConnectedReady = {
            viewModelScope.launch { onRadioConnected() }
        }
        ble.onDisconnected = {
            audio.resetSession()
            if (audio.wanted.value) audio.setStreamState(AudioStreamState.Waiting)
            else audio.setStreamState(AudioStreamState.Off)
        }

        aprsIs.onPacketReceived = { pkt ->
            if (pkt.latitude != null && pkt.longitude != null) {
                val next = _isStations.value.toMutableMap()
                next[pkt.mapDisplayName] = pkt
                if (next.size > 800) {
                    val oldest = next.entries.minByOrNull { it.value.timestampMs }?.key
                    if (oldest != null) next.remove(oldest)
                }
                _isStations.value = next
            }
            addPacket(pkt)
        }

        refreshPhoneLocation()
        loadCachedTles()
        viewModelScope.launch {
            tracker.refreshAmsatStatus()
            recomputePasses()
        }
    }

    fun setShowBleSheet(show: Boolean) { _showBleSheet.value = show }
    fun setChannelScanLimit(limit: Int) { _channelScanLimit.value = limit }
    fun clearLogs() { _logs.value = emptyList() }
    fun clearBanner() { _statusBanner.value = null }

    fun appendLog(msg: String) {
        val line = "[${timeFmt.format(Date())}] $msg"
        _logs.value = (_logs.value + line).takeLast(300)
    }

    fun effectiveIgateCallsign(): String =
        _igateCallsign.value.trim().uppercase(Locale.US).ifEmpty { _aprsConfig.value.fullCallsign }

    fun setIgateEnabled(enabled: Boolean) {
        _igateEnabled.value = enabled
        prefs.edit().putBoolean("igate_enabled", enabled).apply()
    }

    fun setIgateCallsign(call: String) {
        _igateCallsign.value = call.uppercase(Locale.US)
        prefs.edit().putString("igate_call", _igateCallsign.value).apply()
    }

    fun setIgateServer(server: String) {
        _igateServer.value = server
        prefs.edit().putString("igate_server", server).apply()
    }

    fun setAprsIsRadiusKm(km: Int) {
        _aprsIsRadiusKm.value = km
        prefs.edit().putInt("aprs_radius_km", km).apply()
    }

    fun setMapMaxAgeMinutes(mins: Int) {
        _mapMaxAgeMinutes.value = mins
        prefs.edit().putInt("map_max_age_min", mins).apply()
    }

    private fun addPacket(pkt: AprsPacket) {
        _packets.value = (listOf(pkt) + _packets.value).take(300)
    }

    @SuppressLint("MissingPermission")
    fun refreshPhoneLocation() {
        try {
            val lm = getApplication<Application>().getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            var best: Location? = null
            for (p in providers) {
                val loc = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null }
                if (loc != null && (best == null || loc.time > best.time)) best = loc
            }
            if (best != null) {
                _phoneLat.value = best.latitude
                _phoneLon.value = best.longitude
                _phoneAlt.value = best.altitude
            }
        } catch (_: Exception) {
        }
    }

    // MARK: - Radio Lifecycle & Boost

    private suspend fun onRadioConnected() {
        refreshPhoneLocation()
        try {
            ble.handshake(_phoneLat.value, _phoneLon.value, _phoneAlt.value)
        } catch (e: Exception) {
            appendLog("Handshake warning: ${e.message}")
        }

        // Check module boost hook preference
        if (audio.boost.value && !boostAttemptedThisSession) {
            try {
                val st = ble.hookStatus()
                audio.setHooked(st.hooked)
                if (!st.hooked) {
                    boostAttemptedThisSession = true
                    audio.setBoosting(true)
                    ble.fastReconnect = true
                    val res = ble.loadHook()
                    if (res.status == 0) {
                        delay(300L)
                        ble.cycleConnection()
                        return
                    } else {
                        audio.setBoosting(false)
                        ble.fastReconnect = false
                    }
                }
            } catch (_: Exception) {
                audio.setBoosting(false)
                ble.fastReconnect = false
            }
        } else {
            audio.setBoosting(false)
            try {
                audio.setHooked(ble.hookStatus().hooked)
            } catch (_: Exception) {
            }
        }

        // Start audio stream immediately after handshake + boost check so the first APRS packet isn't missed during Flash reads
        if (audio.wanted.value) {
            startAudioStreamNow()
        }

        // Initial read of settings, APRS config & telemetry
        readRadioSettingsInternal(silent = true)
        try {
            _aprsConfig.value = ble.readAprsConfig()
        } catch (_: Exception) {
        }
        refreshTelemetryOnce(includeVfo = true)
    }

    private suspend fun startAudioStreamNow() {
        if (!ble.state.value.isConnected) {
            audio.setStreamState(AudioStreamState.Waiting)
            return
        }
        audio.setStreamState(AudioStreamState.Starting)
        try {
            val rep = ble.audio(1)
            audio.setHooked(rep.hooked)
            if (rep.status == 0) {
                audio.setStreamState(AudioStreamState.On)
            } else {
                audio.setStreamState(AudioStreamState.Failed("Radio status=${rep.status}"))
            }
        } catch (e: Exception) {
            audio.setStreamState(AudioStreamState.Failed(e.message ?: "Audio error"))
        }
    }

    fun syncTimeAndLocationToRadio() {
        viewModelScope.launch {
            refreshPhoneLocation()
            try {
                val fw = ble.handshake(_phoneLat.value, _phoneLon.value, _phoneAlt.value)
                _statusBanner.value = "Synced RTC & GPS ($fw)"
            } catch (e: Exception) {
                _statusBanner.value = "Sync failed: ${e.message}"
            }
        }
    }

    fun rebootRadio() {
        viewModelScope.launch {
            try {
                ble.rebootRadio()
                _statusBanner.value = "Reboot command sent"
            } catch (e: Exception) {
                _statusBanner.value = "Reboot failed: ${e.message}"
            }
        }
    }

    fun toggleAudioStream(on: Boolean) {
        audio.setWanted(on)
        viewModelScope.launch {
            if (!on) {
                audio.resetSession()
                audio.setStreamState(AudioStreamState.Off)
                if (ble.state.value.isConnected) {
                    try { ble.audio(0) } catch (_: Exception) {}
                }
                return@launch
            }
            if (!ble.state.value.isConnected) {
                audio.setStreamState(AudioStreamState.Waiting)
                return@launch
            }
            audio.setStreamState(AudioStreamState.Starting)
            try {
                val rep = ble.audio(1)
                audio.setHooked(rep.hooked)
                if (rep.status == 0) {
                    audio.setStreamState(AudioStreamState.On)
                } else {
                    audio.setStreamState(AudioStreamState.Failed("Radio status=${rep.status}"))
                }
            } catch (e: Exception) {
                audio.setStreamState(AudioStreamState.Failed(e.message ?: "Audio error"))
            }
        }
    }

    fun setAudioBoost(enabled: Boolean) {
        audio.setBoost(enabled)
        if (enabled && ble.state.value.isConnected) {
            viewModelScope.launch {
                try {
                    val st = ble.hookStatus()
                    audio.setHooked(st.hooked)
                    if (!st.hooked) {
                        audio.setBoosting(true)
                        ble.fastReconnect = true
                        val res = ble.loadHook()
                        if (res.status == 0) {
                            delay(300L)
                            ble.cycleConnection()
                        } else {
                            audio.setBoosting(false)
                            ble.fastReconnect = false
                        }
                    }
                } catch (e: Exception) {
                    audio.setBoosting(false)
                    ble.fastReconnect = false
                    appendLog("Boost error: ${e.message}")
                }
            }
        }
    }

    // MARK: - Telemetry Polling (traffic-aware)

    fun startAutoPolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                if (ble.state.value.isConnected && !_isBusy.value && !ble.hasRecentAudioTraffic) {
                    refreshTelemetryOnce(includeVfo = (tick % 4 == 0))
                    tick++
                }
                delay(2500L)
            }
        }
    }

    fun stopAutoPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    fun refreshTelemetry(includeVfo: Boolean = true) {
        viewModelScope.launch { refreshTelemetryOnce(includeVfo) }
    }

    private suspend fun refreshTelemetryOnce(includeVfo: Boolean) {
        if (!ble.state.value.isConnected) return
        try {
            val r = ble.readRssi()
            _noiseLevel.value = r.noise
            _glitchLevel.value = r.glitch
            if (r.vfoADbm != null) _rssiDbmA.value = r.vfoADbm
            if (r.vfoBDbm != null) _rssiDbmB.value = r.vfoBDbm
            if (r.vfoADbm == null && r.vfoBDbm == null && r.rssi > 0) {
                val dbm = (r.rssi / 2) - 160
                if (_stockSettings.value.mainVfoB) _rssiDbmB.value = dbm else _rssiDbmA.value = dbm
            }
        } catch (_: Exception) {
        }

        try {
            val raw = ble.readBatteryRaw()
            if (raw > 100) {
                // Standard K10 battery ADC scaling (~7.4V 2S Li-Ion)
                val v = (raw * 7.60 / 2000.0).coerceIn(5.5, 8.6)
                _batteryVoltage.value = v
                _batteryPercent.value = (((v - 6.6) / (8.35 - 6.6)) * 100.0).roundToInt().coerceIn(0, 100)
            }
        } catch (_: Exception) {
        }

        if (includeVfo) {
            try {
                val stateBytes = ble.readFlash(K10MemoryMap.VFO_STATE_BASE, K10MemoryMap.VFO_STATE_SIZE)
                val screenA = stateBytes.readU16LE(0)
                val screenB = stateBytes.readU16LE(6)
                val isVfoA = screenA >= K10MemoryMap.MAX_CHANNELS
                val isVfoB = screenB >= K10MemoryMap.MAX_CHANNELS
                val chA = readVfoOrMrChannel(screenA, isB = false)
                val chB = readVfoOrMrChannel(screenB, isB = true)
                _vfoA.value = VfoLiveState(isVfoA, chA)
                _vfoB.value = VfoLiveState(isVfoB, chB)
                val activeCh = if (_stockSettings.value.mainVfoB) chB else chA
                if (activeCh != null && activeCh.rxFreqMHz > 18.0) {
                    _currentTuneMHz.value = activeCh.rxFreqMHz
                }
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun readVfoOrMrChannel(slot: Int, isB: Boolean): K10Channel? {
        return try {
            if (slot < K10MemoryMap.MAX_CHANNELS) {
                val raw = ble.readFlash(K10MemoryMap.CHANNELS_BASE + slot * 16L, 16)
                val nameRaw = ble.readFlash(K10MemoryMap.CHANNEL_NAMES_BASE + slot * 16L, 16)
                val attrRaw = ble.readFlash(K10MemoryMap.CHANNEL_ATTR_BASE + slot * 2L, 2)
                K10Channel.decode(slot, raw, nameRaw, attrRaw.readU16LE(0))
            } else {
                val band = (slot - K10MemoryMap.MAX_CHANNELS).coerceIn(0, 6)
                val vfoIdx = band * 2 + if (isB) 1 else 0
                val raw = ble.readFlash(K10MemoryMap.VFO_RECORDS_BASE + vfoIdx * 16L, 16)
                K10Channel.decode(slot, raw)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sMeterFromDbm(dbm: Int?): Int {
        if (dbm == null) return 0
        return ((dbm + 127) / 6).coerceIn(0, 9)
    }

    fun liveTune(rxMHz: Double, txMHz: Double? = null, txToneHz: Double? = null, noAck: Boolean = false, squelch: Int? = null) {
        viewModelScope.launch {
            try {
                val rxHz = (rxMHz * 1_000_000.0).roundToLong()
                val txHz = if (txMHz != null && txMHz > 18.0) (txMHz * 1_000_000.0).roundToLong() else 0L
                val txCt = if (txToneHz != null && txToneHz > 0.0) (txToneHz * 10.0).roundToInt() else 0xFFFF
                ble.liveTune(rxHz = rxHz, txHz = txHz, txCtcssTenths = txCt, noAck = noAck, squelch = squelch)
                _currentTuneMHz.value = rxMHz
                if (!noAck) _statusBanner.value = String.format(Locale.US, "Tuned %.5f MHz", rxMHz)
            } catch (e: Exception) {
                _statusBanner.value = "Tune failed: ${e.message}"
            }
        }
    }

    // MARK: - Channels Read / Write / CSV / BIN

    fun readChannels() {
        if (!ble.state.value.isConnected || _isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Reading channels..."
            try {
                val count = _channelScanLimit.value
                val recData = ble.readFlash(K10MemoryMap.CHANNELS_BASE, count * 16) { _progress.value = it * 0.45f }
                val nameData = ble.readFlash(K10MemoryMap.CHANNEL_NAMES_BASE, count * 16) { _progress.value = 0.45f + it * 0.45f }
                val attrData = ble.readFlash(K10MemoryMap.CHANNEL_ATTR_BASE, count * 2) { _progress.value = 0.90f + it * 0.10f }

                val list = (0 until count).map { i ->
                    val raw = recData.copyOfRange(i * 16, i * 16 + 16)
                    val name = nameData.copyOfRange(i * 16, i * 16 + 16)
                    val attr = attrData.readU16LE(i * 2)
                    K10Channel.decode(i, raw, name, attr)
                }
                _channels.value = list
                val used = list.count { !it.isEmpty }
                _statusBanner.value = "Read $used active channels ($count scanned)"
                appendLog("Read $used/$count channels from radio")
            } catch (e: Exception) {
                _statusBanner.value = "Read channels failed: ${e.message}"
                appendLog("Read channels error: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun writeAllChannels() {
        if (!ble.state.value.isConnected || _isBusy.value || _channels.value.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Writing channels..."
            try {
                val list = _channels.value
                val recOut = ByteArrayOutputStream(list.size * 16)
                val nameOut = ByteArrayOutputStream(list.size * 16)
                val attrOut = ByteArrayOutputStream(list.size * 2)
                for (ch in list) {
                    recOut.write(ch.encode())
                    nameOut.write(ch.encodeName())
                    val aw = ch.attrWord
                    attrOut.write(aw and 0xFF)
                    attrOut.write((aw ushr 8) and 0xFF)
                }
                ble.writeFlash(K10MemoryMap.CHANNELS_BASE, recOut.toByteArray()) { _progress.value = it * 0.45f }
                ble.writeFlash(K10MemoryMap.CHANNEL_NAMES_BASE, nameOut.toByteArray()) { _progress.value = 0.45f + it * 0.45f }
                ble.writeFlash(K10MemoryMap.CHANNEL_ATTR_BASE, attrOut.toByteArray()) { _progress.value = 0.90f + it * 0.08f }
                ble.reloadConfig()
                _progress.value = 1f
                _statusBanner.value = "Wrote ${list.size} channel slots & hot-reloaded"
            } catch (e: Exception) {
                _statusBanner.value = "Write channels failed: ${e.message}"
                appendLog("Write channels error: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveChannelLocally(updated: K10Channel) {
        val list = _channels.value.toMutableList()
        while (list.size <= updated.index) {
            list.add(K10Channel.empty(list.size))
        }
        list[updated.index] = updated
        _channels.value = list
    }

    fun exportChannelsCsv(): String {
        val sb = StringBuilder("Channel,Name,RxMHz,OffsetMHz,OffsetDir,Power,Bandwidth,Modulation,RxCTCSS,TxCTCSS,BCL,TxLock\n")
        for (ch in _channels.value) {
            if (ch.isEmpty) continue
            sb.append(
                String.format(
                    Locale.US,
                    "%d,%s,%.5f,%.5f,%s,%s,%s,%s,%.1f,%.1f,%d,%d\n",
                    ch.index + 1,
                    ch.name.replace(",", " "),
                    ch.rxFreqMHz,
                    ch.txOffsetMHz,
                    ch.offsetDir.name,
                    ch.txPower.name,
                    ch.bandwidth.name,
                    ch.modulation.name,
                    ch.rxCtcssTenths / 10.0,
                    ch.txCtcssTenths / 10.0,
                    if (ch.busyLock) 1 else 0,
                    if (ch.txLock) 1 else 0
                )
            )
        }
        return sb.toString()
    }

    // MARK: - Settings Read / Write / Calibration Backup

    fun updateStockSettings(transform: (K10StockSettings) -> K10StockSettings) {
        _stockSettings.value = transform(_stockSettings.value)
        _settingsDirty.value = true
    }

    fun readRadioSettings() {
        if (!ble.state.value.isConnected || _isBusy.value) return
        viewModelScope.launch { readRadioSettingsInternal(silent = false) }
    }

    private suspend fun readRadioSettingsInternal(silent: Boolean) {
        if (!silent) {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Reading radio settings..."
        }
        try {
            val raw = ble.readFlash(K10MemoryMap.SETTINGS_BASE, K10MemoryMap.SETTINGS_SIZE) {
                if (!silent) _progress.value = it * 0.9f
            }
            var tz = 40
            try {
                val tzBytes = ble.readFlash(K10MemoryMap.TZ_FLASH_ADDR, 1)
                if (tzBytes.isNotEmpty() && (tzBytes[0].toInt() and 0xFF) <= 52) {
                    tz = tzBytes[0].toInt() and 0xFF
                }
            } catch (_: Exception) {
            }
            _stockSettings.value = K10StockSettings.decode(raw, tz)
            _settingsSource.value = SettingsSource.RADIO
            _settingsDirty.value = false
            if (!silent) _statusBanner.value = "Radio settings loaded"
        } catch (e: Exception) {
            if (!silent) _statusBanner.value = "Read settings failed: ${e.message}"
        } finally {
            if (!silent) _isBusy.value = false
        }
    }

    fun writeRadioSettings() {
        if (!ble.state.value.isConnected || _isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Writing radio settings..."
            try {
                val data = _stockSettings.value.encode()
                ble.writeFlash(K10MemoryMap.SETTINGS_BASE, data) { _progress.value = it * 0.85f }
                ble.writeFlash(K10MemoryMap.TZ_FLASH_ADDR, byteArrayOf(_stockSettings.value.timeZoneIndex.toByte()))
                ble.reloadConfig()
                _progress.value = 1f
                _settingsDirty.value = false
                _statusBanner.value = "Settings saved & hot-reloaded"
            } catch (e: Exception) {
                _statusBanner.value = "Write settings failed: ${e.message}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun backupCalibrationSector() {
        if (!ble.state.value.isConnected || _isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Backing up calibration (0x020000)..."
            try {
                val raw = ble.readFlash(K10MemoryMap.CALIBRATION_BASE, K10MemoryMap.CALIBRATION_SIZE) {
                    _progress.value = it
                }
                _calibrationBackup.value = raw
                val digest = MessageDigest.getInstance("SHA-256").digest(raw)
                val sha = digest.joinToString("") { "%02x".format(it) }
                _calibrationSha256.value = sha
                _statusBanner.value = "Calibration backed up (${raw.size} B)"
                appendLog("Calibration 0x020000 backed up, SHA-256=${sha.take(16)}...")
            } catch (e: Exception) {
                _statusBanner.value = "Calibration backup failed: ${e.message}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    // MARK: - APRS Actions

    fun connectAprsIs(centerLat: Double = _phoneLat.value, centerLon: Double = _phoneLon.value) {
        val call = effectiveIgateCallsign()
        val readOnly = call.startsWith("N0CALL")
        aprsIs.connect(_igateServer.value, call, centerLat, centerLon, _aprsIsRadiusKm.value, readOnly)
    }

    fun sendAprsBeacon(commentOverride: String? = null) {
        viewModelScope.launch {
            refreshPhoneLocation()
            val cfg = _aprsConfig.value
            val info = Ax25Aprs.buildPositionInfo(
                lat = _phoneLat.value,
                lon = _phoneLon.value,
                symbolTable = cfg.symTable,
                symbolCode = cfg.symCode,
                comment = commentOverride ?: cfg.comment
            )
            val ax25 = Ax25Aprs.encodeAX25(cfg.fullCallsign, Ax25Aprs.DEFAULT_DEST, cfg.path, info)
            try {
                ble.sendAprsFrame(ax25)
                _tncTxCount.value += 1
                Ax25Aprs.decodeAX25(ax25, AprsDirection.TX)?.let { addPacket(it) }
                _statusBanner.value = "APRS Beacon sent"
            } catch (e: Exception) {
                _statusBanner.value = "Beacon TX failed: ${e.message}"
            }
        }
    }

    fun sendAprsMessage(toCallsign: String, text: String) {
        if (toCallsign.isBlank() || text.isBlank()) return
        viewModelScope.launch {
            val cfg = _aprsConfig.value
            val msgId = ((System.currentTimeMillis() / 1000L) % 1000).toString()
            val info = Ax25Aprs.buildMessageInfo(toCallsign.trim(), text.trim(), msgId)
            val ax25 = Ax25Aprs.encodeAX25(cfg.fullCallsign, Ax25Aprs.DEFAULT_DEST, cfg.path, info)
            try {
                ble.sendAprsFrame(ax25)
                _tncTxCount.value += 1
                Ax25Aprs.decodeAX25(ax25, AprsDirection.TX)?.let { addPacket(it) }
            } catch (e: Exception) {
                _statusBanner.value = "Message TX failed: ${e.message}"
            }
        }
    }

    fun syncRadioAprsLog() {
        if (!ble.state.value.isConnected || _isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            _statusBanner.value = "Syncing radio APRS log (0x0E1000)..."
            try {
                val totalBytes = K10MemoryMap.APRS_LOG_SLOTS * K10MemoryMap.APRS_LOG_SLOT_SIZE
                val raw = ble.readFlash(K10MemoryMap.APRS_LOG_BASE, totalBytes) { _progress.value = it }
                val existingKeys = _packets.value.map { "${it.source}|${it.info}|${it.timestampMs / 1000L}" }.toHashSet()
                val synced = mutableListOf<Pair<Long, AprsPacket>>()
                for (slot in 0 until K10MemoryMap.APRS_LOG_SLOTS) {
                    val off = slot * K10MemoryMap.APRS_LOG_SLOT_SIZE
                    val seq = raw.readU32LE(off)
                    if (seq == 0L || seq == 0xFFFFFFFFL) continue
                    val utc = raw.readU32LE(off + 4)
                    val dirByte = raw[off + 0x14].toInt() and 0xFF
                    val dir = if (dirByte == 'T'.code) AprsDirection.TX else AprsDirection.RX
                    var frameEnd = off + 24
                    val limit = off + K10MemoryMap.APRS_LOG_SLOT_SIZE
                    while (frameEnd < limit) {
                        val b = raw[frameEnd].toInt() and 0xFF
                        if (b == 0x00 || b == 0xFF) break
                        frameEnd++
                    }
                    val frameLen = frameEnd - (off + 24)
                    if (frameLen < 16) continue
                    val ax25 = raw.copyOfRange(off + 24, frameEnd)
                    val parsed = Ax25Aprs.decodeAX25(ax25, dir) ?: continue
                    val tsMs = if (utc > 1_500_000_000L) utc * 1000L else System.currentTimeMillis()
                    val pkt = parsed.copy(timestampMs = tsMs)
                    val key = "${pkt.source}|${pkt.info}|${pkt.timestampMs / 1000L}"
                    if (existingKeys.add(key)) {
                        synced.add(seq to pkt)
                    }
                }
                if (synced.isNotEmpty()) {
                    synced.sortByDescending { it.first }
                    val merged = (synced.map { it.second } + _packets.value)
                        .sortedByDescending { it.timestampMs }
                        .take(300)
                    _packets.value = merged
                }
                _statusBanner.value = "Synced ${synced.size} APRS log entries"
                appendLog("Synced ${synced.size} APRS log entries from radio flash")
            } catch (e: Exception) {
                _statusBanner.value = "APRS log sync failed: ${e.message}"
                appendLog("APRS log sync error: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    // MARK: - Satellites

    private fun loadCachedTles() {
        val updated = _satellites.value.map { sat ->
            val l1 = tlePrefs.getString("tle1_${sat.noradId}", "") ?: ""
            val l2 = tlePrefs.getString("tle2_${sat.noradId}", "") ?: ""
            if (l1.isNotEmpty() && l2.isNotEmpty()) sat.copy(tle1 = l1, tle2 = l2) else sat
        }
        _satellites.value = updated
        if (updated.any { it.tle1.isNotEmpty() }) {
            recomputePasses()
        } else {
            refreshSatelliteTles()
        }
    }

    fun refreshSatelliteTles() {
        if (_tleUpdating.value) return
        viewModelScope.launch {
            _tleUpdating.value = true
            try {
                val norads = _satellites.value.map { it.noradId }.toSet()
                val fetched = SatelliteEngine.fetchTles(norads)
                tracker.refreshAmsatStatus()
                if (fetched.isNotEmpty()) {
                    val editor = tlePrefs.edit()
                    fetched.forEach { (id, pair) ->
                        editor.putString("tle1_$id", pair.first)
                        editor.putString("tle2_$id", pair.second)
                    }
                    editor.apply()
                    _satellites.value = _satellites.value.map { sat ->
                        val pair = fetched[sat.noradId]
                        if (pair != null) sat.copy(tle1 = pair.first, tle2 = pair.second) else sat
                    }
                    appendLog("Updated TLEs for ${fetched.size} satellites")
                }
                recomputePasses()
            } finally {
                _tleUpdating.value = false
            }
        }
    }

    fun setSatFilter(hours: Int, minElDeg: Double) {
        _satForecastHours.value = hours
        _satMinElevationDeg.value = minElDeg
        recomputePasses()
    }

    fun recomputePasses() {
        viewModelScope.launch {
            val filteredSats = _satellites.value.filter { tracker.isListed(it.noradId) }
            val passes = withContext(Dispatchers.Default) {
                SatelliteEngine.predictPasses(
                    satellites = filteredSats,
                    obsLat = _phoneLat.value,
                    obsLon = _phoneLon.value,
                    hours = _satForecastHours.value,
                    minElDeg = _satMinElevationDeg.value
                )
            }
            _upcomingPasses.value = passes
            tracker.ratePasses(passes)
        }
    }

    fun setDopplerTracking(enabled: Boolean, sat: AmateurSatellite) {
        _dopplerTracking.value = enabled
        dopplerJob?.cancel()
        if (!enabled) return
        dopplerJob = viewModelScope.launch {
            while (isActive && _dopplerTracking.value && ble.state.value.isConnected) {
                val la = SatelliteEngine.lookAngle(sat, System.currentTimeMillis(), _phoneLat.value, _phoneLon.value)
                if (la != null) {
                    val dl = la.dopplerDownlinkMHz(sat.downlinkMHz)
                    val ul = if (sat.isReceiveOnly) null else la.dopplerUplinkMHz(sat.uplinkMHz)
                    liveTune(dl, ul, sat.toneHz, noAck = true)
                }
                delay(2000L)
            }
            _dopplerTracking.value = false
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopAutoPolling()
        dopplerJob?.cancel()
        tracker.close()
        audio.stopPlaying()
        audio.resetSession()
        aprsIs.disconnect()
        ble.disconnect()
    }
}
