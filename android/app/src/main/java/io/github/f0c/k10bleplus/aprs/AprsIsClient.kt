package io.github.f0c.k10bleplus.aprs

import io.github.f0c.k10bleplus.protocol.AprsDirection
import io.github.f0c.k10bleplus.protocol.AprsPacket
import io.github.f0c.k10bleplus.protocol.Ax25Aprs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class AprsIsState { OFF, CONNECTING, LOGGED }

class AprsIsClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(AprsIsState.OFF)
    val state: StateFlow<AprsIsState> = _state.asStateFlow()

    private val _verified = MutableStateFlow(false)
    val verified: StateFlow<Boolean> = _verified.asStateFlow()

    private val _activeHost = MutableStateFlow("rotate.aprs2.net")
    val activeHost: StateFlow<String> = _activeHost.asStateFlow()

    private val _rxCount = MutableStateFlow(0)
    val rxCount: StateFlow<Int> = _rxCount.asStateFlow()

    private val _gatedCount = MutableStateFlow(0)
    val gatedCount: StateFlow<Int> = _gatedCount.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    var onPacketReceived: ((AprsPacket) -> Unit)? = null

    private var socket: Socket? = null
    private var writer: BufferedWriter? = null
    private var readerJob: Job? = null

    fun connect(
        host: String,
        callsign: String,
        lat: Double,
        lon: Double,
        radiusKm: Int,
        readOnly: Boolean = false
    ) {
        disconnect()
        val targetHost = if (host == "auto") "rotate.aprs2.net" else host
        _activeHost.value = targetHost
        _state.value = AprsIsState.CONNECTING
        _lastError.value = null

        readerJob = scope.launch {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(targetHost, 14580), 8000)
                s.soTimeout = 60_000
                socket = s
                val br = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                val bw = BufferedWriter(OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))
                writer = bw

                val pass = if (readOnly) -1 else passcode(callsign)
                val filter = String.format(Locale.US, "r/%.3f/%.3f/%d", lat, lon, radiusKm)
                val login = "user $callsign pass $pass vers K10BlePlus-Android 1.0 filter $filter\r\n"
                bw.write(login)
                bw.flush()

                _state.value = AprsIsState.LOGGED
                while (isActive && !s.isClosed) {
                    val line = br.readLine() ?: break
                    if (line.startsWith("# logresp")) {
                        _verified.value = line.contains(" verified")
                    } else if (!line.startsWith("#") && line.isNotBlank()) {
                        val pkt = Ax25Aprs.parseTnc2Line(line, AprsDirection.NET)
                        if (pkt != null) {
                            _rxCount.value += 1
                            onPacketReceived?.invoke(pkt)
                        }
                    }
                }
            } catch (e: Exception) {
                if (_state.value != AprsIsState.OFF) {
                    _lastError.value = e.message ?: "APRS-IS error"
                }
            } finally {
                if (_state.value != AprsIsState.OFF) {
                    _state.value = AprsIsState.OFF
                    _verified.value = false
                }
            }
        }
    }

    fun gateRfPacket(tnc2Line: String, gateCallsign: String) {
        if (_state.value != AprsIsState.LOGGED || !_verified.value) return
        val bw = writer ?: return
        val colon = tnc2Line.indexOf(':')
        if (colon <= 0) return
        val header = tnc2Line.substring(0, colon)
        val info = tnc2Line.substring(colon + 1)
        val gatedLine = "$header,qAR,$gateCallsign:$info\r\n"
        scope.launch {
            try {
                bw.write(gatedLine)
                bw.flush()
                _gatedCount.value += 1
            } catch (_: Exception) {
            }
        }
    }

    fun disconnect() {
        _state.value = AprsIsState.OFF
        _verified.value = false
        readerJob?.cancel()
        readerJob = null
        try {
            writer?.close()
            socket?.close()
        } catch (_: Exception) {
        }
        writer = null
        socket = null
    }

    companion object {
        /** Standard APRS-IS hash passcode algorithm */
        fun passcode(callsign: String): Int {
            val base = callsign.uppercase(Locale.US).substringBefore('-').trim()
            var hash = 0x73e2
            var i = 0
            while (i < base.length) {
                hash = hash xor (base[i].code shl 8)
                if (i + 1 < base.length) hash = hash xor base[i + 1].code
                i += 2
            }
            return hash and 0x7FFF
        }
    }
}
