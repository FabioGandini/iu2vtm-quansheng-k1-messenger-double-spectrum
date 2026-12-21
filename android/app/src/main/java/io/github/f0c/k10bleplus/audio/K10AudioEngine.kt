package io.github.f0c.k10bleplus.audio

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.SystemClock
import io.github.f0c.k10bleplus.protocol.readS16LE
import io.github.f0c.k10bleplus.protocol.readU16LE
import io.github.f0c.k10bleplus.protocol.readU32LE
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
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class K10AudioStatus(
    val open: Boolean,
    val mod: Int,
    val dbm: Int,
    val freq10Hz: Long,
    val dropped: Int
) {
    val modName: String get() = when (mod) { 0 -> "FM"; 1 -> "AM"; 2 -> "USB"; else -> "MOD$mod" }
    val mhzText: String get() {
        var s = String.format(Locale.US, "%.5f", freq10Hz / 100_000.0)
        while (s.endsWith("0") && s.length - s.indexOf('.') > 4) s = s.dropLast(1)
        return s
    }
    val label: String get() = "$modName-$mhzText"

    companion object {
        fun decode(b: ByteArray): K10AudioStatus? {
            if (b.size < 12) return null
            val w0 = b.readU16LE(0)
            return K10AudioStatus(
                open = (w0 and 1) != 0,
                mod = (w0 ushr 8) and 0xFF,
                dbm = b.readS16LE(2),
                freq10Hz = b.readU32LE(4),
                dropped = b.readU16LE(10)
            )
        }
    }
}

data class AudioRecording(
    val file: File,
    val title: String,
    val dateMs: Long,
    val durationSec: Double
)

data class ActiveSatelliteTag(
    val name: String,
    val freq10Hz: Long
)

sealed class AudioStreamState {
    data object Off : AudioStreamState()
    data object Waiting : AudioStreamState()
    data object Starting : AudioStreamState()
    data object On : AudioStreamState()
    data class Failed(val message: String) : AudioStreamState()
}

/**
 * Decodes BLE ADPCM (0x07E6, 320 samples @ 8000.8 Hz) and legacy 12-bit frames,
 * plays live via AudioTrack, records squelch-gated WAV files, and runs live + offline SSTV decoding.
 */
class K10AudioEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
    private val picturesDir = File(context.filesDir, "sstv").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("k10_audio_prefs", Context.MODE_PRIVATE)

    private val _streamState = MutableStateFlow<AudioStreamState>(AudioStreamState.Off)
    val streamState: StateFlow<AudioStreamState> = _streamState.asStateFlow()

    private val _wanted = MutableStateFlow(prefs.getBoolean("wanted", false))
    val wanted: StateFlow<Boolean> = _wanted.asStateFlow()

    private val _monitor = MutableStateFlow(prefs.getBoolean("monitor", false))
    val monitor: StateFlow<Boolean> = _monitor.asStateFlow()

    private val _record = MutableStateFlow(prefs.getBoolean("record", true))
    val record: StateFlow<Boolean> = _record.asStateFlow()

    private val _sstv = MutableStateFlow(prefs.getBoolean("sstv", true))
    val sstv: StateFlow<Boolean> = _sstv.asStateFlow()

    private val _boost = MutableStateFlow(prefs.getBoolean("boost", false))
    val boost: StateFlow<Boolean> = _boost.asStateFlow()

    private val _isBoosting = MutableStateFlow(false)
    val isBoosting: StateFlow<Boolean> = _isBoosting.asStateFlow()

    private val _hooked = MutableStateFlow<Boolean?>(null)
    val hooked: StateFlow<Boolean?> = _hooked.asStateFlow()

    private val _status = MutableStateFlow<K10AudioStatus?>(null)
    val status: StateFlow<K10AudioStatus?> = _status.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _recSeconds = MutableStateFlow<Double?>(null)
    val recSeconds: StateFlow<Double?> = _recSeconds.asStateFlow()

    private val _framesReceived = MutableStateFlow(0L)
    val framesReceived: StateFlow<Long> = _framesReceived.asStateFlow()

    private val _framesLost = MutableStateFlow(0L)
    val framesLost: StateFlow<Long> = _framesLost.asStateFlow()

    private val _recordings = MutableStateFlow<List<AudioRecording>>(emptyList())
    val recordings: StateFlow<List<AudioRecording>> = _recordings.asStateFlow()

    private val _pictures = MutableStateFlow<List<File>>(emptyList())
    val pictures: StateFlow<List<File>> = _pictures.asStateFlow()

    private val _liveImage = MutableStateFlow<Bitmap?>(null)
    val liveImage: StateFlow<Bitmap?> = _liveImage.asStateFlow()

    private val _liveInfo = MutableStateFlow("")
    val liveInfo: StateFlow<String> = _liveInfo.asStateFlow()

    private val _decodingPath = MutableStateFlow<String?>(null)
    val decodingPath: StateFlow<String?> = _decodingPath.asStateFlow()

    private val _sstvNotice = MutableStateFlow<String?>(null)
    val sstvNotice: StateFlow<String?> = _sstvNotice.asStateFlow()

    private val _playingPath = MutableStateFlow<String?>(null)
    val playingPath: StateFlow<String?> = _playingPath.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackTimeSec = MutableStateFlow(0.0)
    val playbackTimeSec: StateFlow<Double> = _playbackTimeSec.asStateFlow()

    private val _playbackDurationSec = MutableStateFlow(0.0)
    val playbackDurationSec: StateFlow<Double> = _playbackDurationSec.asStateFlow()

    @Volatile var activeSatellite: ActiveSatelliteTag? = null
    var onStatusCallback: (() -> Unit)? = null

    private var audioTrack: AudioTrack? = null
    private var mediaPlayer: MediaPlayer? = null
    private var playbackTickerJob: Job? = null

    private var lastSeq: Int? = null
    private var wavWriter: WavWriter? = null
    private var recStartMs: Long = 0L
    private var recLastAudioUptimeMs: Long = 0L
    private var recLabel: String = "REC"
    private var lastHeardMhz: String? = null
    private var lastHeardSat: String? = null
    private var hangCheckJob: Job? = null

    private val sstvLock = Any()
    private var liveSstvDecoder: SstvDecoder? = null
    private var lastLiveLines = -1

    init {
        recoverInterruptedRecording()
        reloadRecordings()
        reloadPictures()
        if (_sstv.value) initLiveSstvDecoder()
    }

    private fun recoverInterruptedRecording() {
        val tmp = File(recordingsDir, ".recording.wav")
        if (tmp.exists() && tmp.length() > 44L) {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(tmp.lastModified()))
            tmp.renameTo(uniqueFile(recordingsDir, "REC_$stamp", ".wav"))
        } else if (tmp.exists()) {
            tmp.delete()
        }
    }

    private fun initLiveSstvDecoder() {
        synchronized(sstvLock) {
            val modes = if (activeSatellite != null) SstvMode.satellite else SstvMode.all
            val d = SstvDecoder(SAMPLE_RATE, modes)
            d.onUpdate = { img ->
                if (img.lines != lastLiveLines) {
                    lastLiveLines = img.lines
                    _liveImage.value = toBitmap(img)
                    _liveInfo.value = "${img.mode.name} · ${img.lines}/${img.mode.height}"
                }
            }
            d.onFinish = { img ->
                lastLiveLines = -1
                _liveImage.value = null
                _liveInfo.value = ""
                saveSstvImage(img, Date(), lastHeardMhz, lastHeardSat)
            }
            liveSstvDecoder = d
        }
    }

    fun clearSstvNotice() { _sstvNotice.value = null }

    fun setWanted(on: Boolean) {
        _wanted.value = on
        prefs.edit().putBoolean("wanted", on).apply()
    }

    fun setStreamState(st: AudioStreamState) { _streamState.value = st }
    fun setBoosting(b: Boolean) { _isBoosting.value = b }
    fun setHooked(h: Boolean?) { _hooked.value = h }

    fun setMonitor(on: Boolean) {
        _monitor.value = on
        prefs.edit().putBoolean("monitor", on).apply()
        if (!on) releaseAudioTrack()
    }

    fun setRecord(on: Boolean) {
        _record.value = on
        prefs.edit().putBoolean("record", on).apply()
        if (!on) finishRecording()
    }

    fun setSstv(on: Boolean) {
        _sstv.value = on
        prefs.edit().putBoolean("sstv", on).apply()
        synchronized(sstvLock) {
            if (on) {
                if (liveSstvDecoder == null) initLiveSstvDecoder()
            } else {
                liveSstvDecoder?.finish()
                liveSstvDecoder = null
                lastLiveLines = -1
                _liveImage.value = null
                _liveInfo.value = ""
            }
        }
    }

    fun setBoost(on: Boolean) {
        _boost.value = on
        prefs.edit().putBoolean("boost", on).apply()
    }

    fun onStatusPacket(body: ByteArray) {
        val st = K10AudioStatus.decode(body) ?: return
        _status.value = st
        if (st.open) {
            val sat = activeSatellite
            if (sat != null && abs(st.freq10Hz - sat.freq10Hz) < 2000L) {
                val nomMhz = formatFreq10Hz(sat.freq10Hz)
                recLabel = "${st.modName}-${nomMhz}_${sat.name}"
                lastHeardMhz = nomMhz
                lastHeardSat = sat.name
            } else {
                recLabel = st.label
                lastHeardMhz = st.mhzText
                lastHeardSat = null
            }
        } else {
            _level.value = 0f
        }
        onStatusCallback?.invoke()
    }

    fun onAdpcmFrame(body: ByteArray, arrivedAtMs: Long) {
        val decoded = decodeAdpcm(body) ?: return
        val (seq, gap, samples) = decoded
        var missedSamples = 0
        if (!gap && lastSeq != null) {
            val miss = (seq - lastSeq!! - 1) and 0xFF
            if (miss in 1..24) {
                _framesLost.value += miss
                missedSamples = miss * ADPCM_SAMPLES
            }
        }
        lastSeq = seq
        _framesReceived.value += 1
        processPcm(samples, arrivedAtMs, missedSamples)
    }

    fun onLegacy12BitFrame(data: ByteArray, arrivedAtMs: Long) {
        val samples = decodeLegacy12Bit(data) ?: return
        _framesReceived.value += 1
        processPcm(samples, arrivedAtMs, 0)
    }

    private fun processPcm(samples: ShortArray, arrivedAtMs: Long, missedSilenceSamples: Int) {
        var sumSq = 0.0
        for (s in samples) {
            val f = s / 32768.0
            sumSq += f * f
        }
        _level.value = sqrt(sumSq / samples.size).toFloat()

        if (_monitor.value) {
            ensureAudioTrack().write(samples, 0, samples.size, AudioTrack.WRITE_NON_BLOCKING)
        }

        if (_record.value) {
            recLastAudioUptimeMs = arrivedAtMs
            if (wavWriter == null) {
                val tmp = File(recordingsDir, ".recording.wav")
                wavWriter = WavWriter(tmp)
                recStartMs = System.currentTimeMillis()
                startHangWatcher()
            }
            if (missedSilenceSamples > 0) {
                wavWriter?.append(ShortArray(missedSilenceSamples))
            }
            wavWriter?.append(samples)
            _recSeconds.value = (wavWriter?.sampleCount ?: 0) / SAMPLE_RATE
        }

        if (_sstv.value) {
            scope.launch(Dispatchers.Default) {
                synchronized(sstvLock) {
                    val d = liveSstvDecoder ?: return@synchronized
                    if (missedSilenceSamples > 0) d.feed(ShortArray(missedSilenceSamples))
                    d.feed(samples)
                }
            }
        }
    }

    private fun startHangWatcher() {
        hangCheckJob?.cancel()
        hangCheckJob = scope.launch {
            while (isActive && wavWriter != null) {
                delay(400L)
                val idleMs = SystemClock.uptimeMillis() - recLastAudioUptimeMs
                val sstvActive = synchronized(sstvLock) { liveSstvDecoder?.current != null }
                if (idleMs > 2000L && _status.value?.open != true && !sstvActive) {
                    finishRecording()
                    break
                }
            }
        }
    }

    @Synchronized
    fun finishRecording() {
        val w = wavWriter ?: return
        wavWriter = null
        _recSeconds.value = null
        val samples = w.sampleCount
        w.close()
        val duration = samples / SAMPLE_RATE
        if (duration < 0.2) {
            w.file.delete()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(recStartMs))
        val safeLabel = recLabel.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dest = uniqueFile(recordingsDir, "${safeLabel}_$stamp", ".wav")
        w.file.renameTo(dest)
        reloadRecordings()
    }

    fun resetSession() {
        lastSeq = null
        _level.value = 0f
        finishRecording()
        synchronized(sstvLock) {
            liveSstvDecoder?.finish()
            if (_sstv.value) initLiveSstvDecoder() else liveSstvDecoder = null
            lastLiveLines = -1
            _liveImage.value = null
            _liveInfo.value = ""
        }
        releaseAudioTrack()
    }

    // MARK: - Offline SSTV Decode from Recording

    fun decodeSstvFromRecording(rec: AudioRecording, onDone: (Int) -> Unit = {}) {
        if (_decodingPath.value != null) return
        _decodingPath.value = rec.file.absolutePath
        scope.launch(Dispatchers.Default) {
            val found = ArrayList<SstvImage>()
            try {
                val pcm = readWavPcm(rec.file)
                if (pcm != null && pcm.isNotEmpty()) {
                    val d = SstvDecoder(SAMPLE_RATE, SstvMode.all)
                    d.onFinish = { found.add(it) }
                    var i = 0
                    while (i < pcm.size) {
                        val end = min(i + 8000, pcm.size)
                        d.feed(pcm.copyOfRange(i, end))
                        i = end
                    }
                    d.finish()
                }
                val baseName = rec.file.nameWithoutExtension
                val parts = baseName.split("_")
                val freqPart = parts.firstOrNull()?.substringAfter('-', "")?.ifEmpty { null }
                val satPart = if (parts.size > 2) parts[1] else null
                for (img in found) {
                    val atDate = Date(rec.dateMs + (img.heardEndSample / SAMPLE_RATE * 1000.0).toLong())
                    saveSstvImage(img, atDate, freqPart, satPart)
                }
            } finally {
                _decodingPath.value = null
                onDone(found.size)
            }
        }
    }

    private fun saveSstvImage(img: SstvImage, at: Date, freq: String?, sat: String?) {
        val bmp = toBitmap(img) ?: return
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(at)
        val parts = mutableListOf("SSTV", img.mode.name.replace(" ", ""))
        if (!freq.isNullOrBlank()) parts.add(freq)
        if (!sat.isNullOrBlank()) parts.add(sat)
        parts.add(stamp)
        val dest = uniqueFile(picturesDir, parts.joinToString("_"), ".png")
        try {
            FileOutputStream(dest).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            reloadPictures()
        } catch (_: Exception) {
        }
    }

    fun reloadRecordings() {
        val list = recordingsDir.listFiles { f -> f.isFile && f.name.endsWith(".wav") && !f.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                val dataBytes = max(0L, f.length() - 44L)
                val sec = dataBytes / (2.0 * WAV_RATE)
                val parts = f.nameWithoutExtension.split("_")
                val first = parts.firstOrNull() ?: f.nameWithoutExtension
                val title = if (parts.size > 2) "${parts[1]} · ${first.replace('-', ' ')} MHz"
                else if (first.contains('-')) "${first.replace('-', ' ')} MHz"
                else first
                AudioRecording(f, title, f.lastModified(), sec)
            } ?: emptyList()
        _recordings.value = list
    }

    fun reloadPictures() {
        val list = picturesDir.listFiles { f -> f.isFile && f.name.endsWith(".png") && !f.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        _pictures.value = list
    }

    fun deleteRecording(file: File) {
        if (_playingPath.value == file.absolutePath) stopPlaying()
        file.delete()
        reloadRecordings()
    }

    fun deleteAllRecordings() {
        stopPlaying()
        recordingsDir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }?.forEach { it.delete() }
        reloadRecordings()
    }

    fun deletePicture(file: File) {
        file.delete()
        reloadPictures()
    }

    fun deleteAllPictures() {
        picturesDir.listFiles { f -> f.isFile && f.name.endsWith(".png") }?.forEach { it.delete() }
        reloadPictures()
    }

    // MARK: - Playback

    fun togglePlay(rec: AudioRecording) {
        if (_playingPath.value == rec.file.absolutePath && mediaPlayer != null) {
            val mp = mediaPlayer!!
            if (mp.isPlaying) {
                mp.pause()
                _isPlaying.value = false
            } else {
                mp.start()
                _isPlaying.value = true
            }
            return
        }
        stopPlaying()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(rec.file.absolutePath)
                prepare()
                setOnCompletionListener {
                    _isPlaying.value = false
                    _playbackTimeSec.value = 0.0
                }
                start()
            }
            mediaPlayer = mp
            _playingPath.value = rec.file.absolutePath
            _playbackDurationSec.value = max(0.1, mp.duration / 1000.0)
            _playbackTimeSec.value = 0.0
            _isPlaying.value = true
            playbackTickerJob?.cancel()
            playbackTickerJob = scope.launch {
                while (isActive && mediaPlayer != null) {
                    val p = mediaPlayer ?: break
                    if (p.isPlaying) {
                        _playbackTimeSec.value = p.currentPosition / 1000.0
                    }
                    delay(150L)
                }
            }
        } catch (_: Exception) {
            stopPlaying()
        }
    }

    fun seekPlayback(seconds: Double) {
        val mp = mediaPlayer ?: return
        mp.seekTo((seconds * 1000.0).toInt().coerceIn(0, mp.duration))
        _playbackTimeSec.value = seconds
    }

    fun stopPlaying() {
        playbackTickerJob?.cancel()
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        _playingPath.value = null
        _isPlaying.value = false
        _playbackTimeSec.value = 0.0
    }

    private fun ensureAudioTrack(): AudioTrack {
        audioTrack?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
        val minBuf = AudioTrack.getMinBufferSize(
            WAV_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(WAV_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuf, 4096))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track
        return track
    }

    private fun releaseAudioTrack() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
    }

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var f = File(dir, "$base$ext")
        var k = 2
        while (f.exists()) {
            f = File(dir, "$base-$k$ext")
            k++
        }
        return f
    }

    private fun formatFreq10Hz(freq10Hz: Long): String {
        var s = String.format(Locale.US, "%.5f", freq10Hz / 100_000.0)
        while (s.endsWith("0") && s.length - s.indexOf('.') > 4) s = s.dropLast(1)
        return s
    }

    private class WavWriter(val file: File) {
        private val raf = RandomAccessFile(file, "rw")
        var sampleCount: Int = 0
            private set
        private var sincePatch = 0

        init {
            raf.setLength(0)
            raf.write(buildHeader(0))
        }

        fun append(samples: ShortArray) {
            val bytes = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val s = samples[i].toInt()
                bytes[i * 2] = (s and 0xFF).toByte()
                bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            raf.write(bytes)
            sampleCount += samples.size
            sincePatch += samples.size
            if (sincePatch >= WAV_RATE * 5) patch()
        }

        private fun patch() {
            sincePatch = 0
            val pos = raf.filePointer
            raf.seek(0)
            raf.write(buildHeader(sampleCount * 2))
            raf.seek(pos)
        }

        fun close() {
            try {
                patch()
                raf.close()
            } catch (_: Exception) {
            }
        }

        private fun buildHeader(dataBytes: Int): ByteArray {
            val h = ByteArray(44)
            fun str(off: Int, s: String) = s.forEachIndexed { i, c -> h[off + i] = c.code.toByte() }
            fun u32(off: Int, v: Int) {
                h[off] = (v and 0xFF).toByte()
                h[off + 1] = ((v ushr 8) and 0xFF).toByte()
                h[off + 2] = ((v ushr 16) and 0xFF).toByte()
                h[off + 3] = ((v ushr 24) and 0xFF).toByte()
            }
            fun u16(off: Int, v: Int) {
                h[off] = (v and 0xFF).toByte()
                h[off + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            str(0, "RIFF"); u32(4, 36 + dataBytes); str(8, "WAVE")
            str(12, "fmt "); u32(16, 16); u16(20, 1); u16(22, 1)
            u32(24, WAV_RATE); u32(28, WAV_RATE * 2); u16(32, 2); u16(34, 16)
            str(36, "data"); u32(40, dataBytes)
            return h
        }
    }

    companion object {
        const val SAMPLE_RATE = 8000.8
        const val WAV_RATE = 8001
        const val ADPCM_SAMPLES = 320

        fun toBitmap(img: SstvImage): Bitmap? {
            val w = img.mode.width
            val h = img.mode.height
            if (img.rgba.size < w * h * 4) return null
            val px = IntArray(w * h)
            var oi = 0
            for (i in px.indices) {
                val r = img.rgba[oi].toInt() and 0xFF
                val g = img.rgba[oi + 1].toInt() and 0xFF
                val b = img.rgba[oi + 2].toInt() and 0xFF
                val a = img.rgba[oi + 3].toInt() and 0xFF
                px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                oi += 4
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }

        fun readWavPcm(file: File): ShortArray? {
            return try {
                val bytes = file.readBytes()
                if (bytes.size <= 44) return null
                val count = (bytes.size - 44) / 2
                val out = ShortArray(count)
                for (i in 0 until count) {
                    val lo = bytes[44 + i * 2].toInt() and 0xFF
                    val hi = bytes[44 + i * 2 + 1].toInt()
                    out[i] = ((hi shl 8) or lo).toShort()
                }
                out
            } catch (_: Exception) {
                null
            }
        }

        private val IMA_INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        private val IMA_STEP = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230,
            253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
            1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327,
            3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487,
            12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )

        fun decodeAdpcm(b: ByteArray): Triple<Int, Boolean, ShortArray>? {
            if (b.size < 5 + ADPCM_SAMPLES / 2) return null
            var pred = b.readS16LE(2)
            var idx = min(b[4].toInt() and 0xFF, 88)
            val out = ShortArray(ADPCM_SAMPLES)
            for (i in 0 until ADPCM_SAMPLES) {
                val byteVal = b[5 + i / 2].toInt() and 0xFF
                val c = (byteVal ushr ((i and 1) * 4)) and 0x0F
                val step = IMA_STEP[idx]
                var diff = step ushr 3
                if ((c and 4) != 0) diff += step
                if ((c and 2) != 0) diff += step ushr 1
                if ((c and 1) != 0) diff += step ushr 2
                pred = (pred + if ((c and 8) != 0) -diff else diff).coerceIn(-32768, 32767)
                idx = (idx + IMA_INDEX[c and 7]).coerceIn(0, 88)
                out[i] = pred.toShort()
            }
            val seq = b[0].toInt() and 0xFF
            val gap = ((b[1].toInt() and 0xFF) and 1) != 0
            return Triple(seq, gap, out)
        }

        fun decodeLegacy12Bit(d: ByteArray): ShortArray? {
            if (d.size != 182 || (d[0].toInt() and 0xFF) < 0xC0) return null
            val out = ShortArray(120)
            var idx = 0
            var i = 2
            while (i < 182) {
                val b0 = d[i].toInt() and 0xFF
                val b1 = d[i + 1].toInt() and 0xFF
                val b2 = d[i + 2].toInt() and 0xFF
                val x = b0 or ((b1 and 0x0F) shl 8)
                val y = (b1 ushr 4) or (b2 shl 4)
                out[idx++] = ((x - 2048) * 16).coerceIn(-32768, 32767).toShort()
                out[idx++] = ((y - 2048) * 16).coerceIn(-32768, 32767).toShort()
                i += 3
            }
            return out
        }
    }
}
