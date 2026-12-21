package io.github.f0c.k10bleplus.protocol

import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object K10MemoryMap {
    const val CHANNELS_BASE = 0x0C0000L
    const val CHANNEL_RECORD_SIZE = 16
    const val CHANNEL_NAMES_BASE = 0x0C4000L
    const val CHANNEL_ATTR_BASE = 0x0C8000L
    const val VFO_RECORDS_BASE = 0x0C9000L
    const val MAX_CHANNELS = 1024

    const val SETTINGS_BASE = 0x0CA000L
    const val SETTINGS_SIZE = 0x180
    const val VFO_STATE_BASE = 0x0CA010L
    const val VFO_STATE_SIZE = 0x10

    const val APRS_CONFIG_BASE = 0x0E0000L
    const val TZ_FLASH_ADDR = 0x0E0F00L
    const val APRS_LOG_BASE = 0x0E1000L
    const val APRS_LOG_SLOT_SIZE = 256
    const val APRS_LOG_SLOTS = 240
    const val APRS_LOG_SLOTS_PER_SECTOR = 16

    const val CALIBRATION_BASE = 0x020000L
    const val CALIBRATION_SIZE = 0x1000
    const val BATTERY_CAL_OFFSET = 0x0118

    val ctcssOptionsTenths = intArrayOf(
        670, 693, 719, 744, 770, 797, 825, 854, 885, 915,
        948, 974, 1000, 1035, 1072, 1109, 1148, 1188, 1230, 1273,
        1318, 1365, 1413, 1462, 1514, 1567, 1598, 1622, 1655, 1679,
        1713, 1738, 1773, 1799, 1835, 1862, 1899, 1928, 1966, 1995,
        2035, 2065, 2107, 2181, 2257, 2291, 2336, 2418, 2503, 2541
    )

    fun ctcssIndex(tenths: Int): Int {
        var bestIdx = 0
        var bestDiff = Int.MAX_VALUE
        for (i in ctcssOptionsTenths.indices) {
            val d = abs(ctcssOptionsTenths[i] - tenths)
            if (d < bestDiff) {
                bestDiff = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun ctcssTenths(index: Int): Int =
        if (index in ctcssOptionsTenths.indices) ctcssOptionsTenths[index] else 0
}

enum class K10TxPower(val label: String, val shortLabel: String, val firmwareCode: Int) {
    LOW("Low", "L", 1),
    MEDIUM("Mid", "M", 6),
    HIGH("High", "H", 7),
    USER("User", "U", 0);

    companion object {
        fun fromFirmwareCode(code: Int): K10TxPower = when (code and 7) {
            0 -> USER
            6 -> MEDIUM
            7 -> HIGH
            else -> LOW
        }
    }
}

enum class K10Bandwidth(val code: Int, val label: String, val shortLabel: String) {
    WIDE(0, "Wide 25k", "25k"),
    NARROW(1, "Narrow 12.5k", "12.5k");

    companion object {
        fun fromCode(c: Int): K10Bandwidth = if ((c and 1) == 1) NARROW else WIDE
    }
}

enum class K10Modulation(val code: Int, val label: String) {
    FM(0, "FM"),
    AM(1, "AM"),
    USB(2, "USB");

    companion object {
        fun fromCode(c: Int): K10Modulation = entries.firstOrNull { it.code == c } ?: FM
    }
}

enum class K10OffsetDirection(val code: Int, val label: String) {
    NONE(0, "Off"),
    PLUS(1, "+ Offset"),
    MINUS(2, "- Offset");

    companion object {
        fun fromCode(c: Int): K10OffsetDirection = entries.firstOrNull { it.code == c } ?: NONE
    }
}

data class K10Channel(
    val index: Int,
    val rxFreq10Hz: Long = 0L,
    val txOffset10Hz: Long = 0L,
    val offsetDir: K10OffsetDirection = K10OffsetDirection.NONE,
    val txPower: K10TxPower = K10TxPower.HIGH,
    val bandwidth: K10Bandwidth = K10Bandwidth.WIDE,
    val modulation: K10Modulation = K10Modulation.FM,
    val stepIndex: Int = 4,
    val rxCtcssTenths: Int = 0,
    val txCtcssTenths: Int = 0,
    val busyLock: Boolean = false,
    val txLock: Boolean = false,
    val compander: Int = 0,
    val scanlistMask: Int = 0,
    val name: String = ""
) {
    val isEmpty: Boolean get() = rxFreq10Hz == 0L || rxFreq10Hz == 0xFFFF_FFFFL

    val rxFreqMHz: Double get() = rxFreq10Hz / 100_000.0
    val txOffsetMHz: Double get() = txOffset10Hz / 100_000.0

    val stepKHz: Double
        get() = if (stepIndex in STEP_TABLE_KHZ.indices) STEP_TABLE_KHZ[stepIndex] else 12.5

    val formattedStep: String
        get() {
            val s = stepKHz
            return if (s % 1.0 == 0.0) String.format(Locale.US, "%.0fk", s)
            else String.format(Locale.US, "%.2fk", s).replace("0k", "k")
        }

    val formattedRxFreq: String
        get() = if (isEmpty) "Empty" else String.format(Locale.US, "%.5f MHz", rxFreqMHz)

    val formattedTone: String
        get() = when {
            rxCtcssTenths == 0 && txCtcssTenths == 0 -> "No Tone"
            rxCtcssTenths == txCtcssTenths -> String.format(Locale.US, "CTCSS %.1f", rxCtcssTenths / 10.0)
            else -> String.format(Locale.US, "R:%.1f / T:%.1f", rxCtcssTenths / 10.0, txCtcssTenths / 10.0)
        }

    val attrWord: Int
        get() {
            if (isEmpty) return 0x0007
            val f = rxFreqMHz
            val band = when {
                f < 76.0 -> 0
                f < 108.0 -> 1
                f < 174.0 -> 2
                f < 350.0 -> 3
                f < 400.0 -> 4
                f < 470.0 -> 5
                else -> 6
            }
            return (band and 0x7) or ((compander and 0x3) shl 3) or ((scanlistMask and 0xFF) shl 8)
        }

    fun encode(): ByteArray {
        if (isEmpty) return ByteArray(K10MemoryMap.CHANNEL_RECORD_SIZE) { 0xFF.toByte() }
        val out = ByteArray(16)
        writeU32(out, 0, rxFreq10Hz)
        writeU32(out, 4, txOffset10Hz)
        val rxType = if (rxCtcssTenths > 0) 1 else 0
        val txType = if (txCtcssTenths > 0) 1 else 0
        out[8] = (if (rxType == 1) K10MemoryMap.ctcssIndex(rxCtcssTenths) else 0).toByte()
        out[9] = (if (txType == 1) K10MemoryMap.ctcssIndex(txCtcssTenths) else 0).toByte()
        out[10] = ((txType shl 4) or rxType).toByte()
        out[11] = ((modulation.code shl 4) or offsetDir.code).toByte()
        out[12] = (
            ((if (txLock) 1 else 0) shl 6) or
            ((if (busyLock) 1 else 0) shl 5) or
            ((txPower.firmwareCode and 0x07) shl 2) or
            ((bandwidth.code and 1) shl 1)
        ).toByte()
        out[13] = 0
        out[14] = (stepIndex and 0xFF).toByte()
        out[15] = 0
        return out
    }

    fun encodeName(): ByteArray {
        val out = ByteArray(16)
        val bytes = name.take(10).toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(bytes, 0, out, 0, min(bytes.size, 10))
        return out
    }

    companion object {
        val STEP_TABLE_KHZ = doubleArrayOf(
            2.5, 5.0, 6.25, 10.0, 12.5, 25.0, 8.33,
            0.01, 0.05, 0.1, 0.25, 0.5, 1.0, 1.25, 9.0, 15.0, 20.0, 30.0, 50.0, 100.0
        )

        fun empty(index: Int): K10Channel = K10Channel(index = index)

        fun fromMHz(rxMHz: Double): Long = max(0L, (rxMHz * 100_000.0).roundToLong())

        fun decode(index: Int, raw: ByteArray, nameRaw: ByteArray? = null, attrWord: Int = 0): K10Channel {
            if (raw.size < K10MemoryMap.CHANNEL_RECORD_SIZE) return empty(index)
            val rxf = raw.readU32LE(0)
            if (rxf == 0L || rxf == 0xFFFF_FFFFL || (attrWord and 0x7) == 7) return empty(index)
            val off = raw.readU32LE(4)
            val rxCode = raw[8].toInt() and 0xFF
            val txCode = raw[9].toInt() and 0xFF
            val codeTypes = raw[10].toInt() and 0xFF
            val rxCodeType = codeTypes and 0x0F
            val txCodeType = (codeTypes ushr 4) and 0x0F
            val dirMod = raw[11].toInt() and 0xFF
            val dir = K10OffsetDirection.fromCode(min(2, dirMod and 0x0F))
            val mod = K10Modulation.fromCode(min(2, (dirMod ushr 4) and 0x0F))
            val d4 = raw[12].toInt() and 0xFF
            val bw = K10Bandwidth.fromCode((d4 ushr 1) and 1)
            val pwr = K10TxPower.fromFirmwareCode((d4 ushr 2) and 0x07)
            val bcl = ((d4 ushr 5) and 1) != 0
            val txLock = ((d4 ushr 6) and 1) != 0
            val step = raw[14].toInt() and 0xFF

            val rxCt = if (rxCodeType == 1) K10MemoryMap.ctcssTenths(rxCode) else 0
            val txCt = if (txCodeType == 1) K10MemoryMap.ctcssTenths(txCode) else 0
            val chName = nameRaw?.readCString(0, 10) ?: ""

            return K10Channel(
                index = index,
                rxFreq10Hz = rxf,
                txOffset10Hz = off,
                offsetDir = dir,
                txPower = pwr,
                bandwidth = bw,
                modulation = mod,
                stepIndex = step,
                rxCtcssTenths = rxCt,
                txCtcssTenths = txCt,
                busyLock = bcl,
                txLock = txLock,
                compander = (attrWord ushr 3) and 0x3,
                scanlistMask = (attrWord ushr 8) and 0xFF,
                name = chName
            )
        }

        private fun writeU32(buf: ByteArray, offset: Int, value: Long) {
            buf[offset] = (value and 0xFFL).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
            buf[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
            buf[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
        }
    }
}

data class K10StockSettings(
    val squelch: Int = 1,
    val txTotMinutes: Int = 11,
    val keyLock: Boolean = false,
    val voxEnable: Boolean = false,
    val voxLevel: Int = 1,
    val micGain: Int = 4,
    val channelDisplayMode: Int = 0,
    val crossBand: Boolean = false,
    val batterySave: Int = 4,
    val dualWatch: Boolean = true,
    val backlightSec: Int = 12,
    val tailEliminate: Boolean = true,
    val narrowFm: Boolean = false,
    val keyBeep: Boolean = true,
    val keyMLong: Int = 0,
    val sideKey1Short: Int = 3,
    val sideKey1Long: Int = 26,
    val sideKey2Short: Int = 6,
    val sideKey2Long: Int = 27,
    val scanResumeRaw: Int = 14,
    val autoKeyLockSteps: Int = 0,
    val powerOnDisplay: Int = 3,
    val rogerMode: Int = 0,
    val rpSte: Int = 0,
    val mainVfoB: Boolean = false,
    val bootMsgLine1: String = "",
    val bootMsgLine2: String = "",
    val sideTone: Boolean = true,
    val dtmfUpCode: String = "12345",
    val dtmfDownCode: String = "54321",
    val fLock: Int = 0,
    val liveDtmf: Boolean = false,
    val batteryText: Int = 1,
    val micBar: Boolean = true,
    val backlightTxRx: Int = 3,
    val sideKey3Short: Int = 28,
    val sideKey3Long: Int = 29,
    val bleEnable: Boolean = true,
    val lockScope: Int = 0,
    val sleepMinutes: Int = 60,
    val rxTimer: Boolean = false,
    val lcdContrast: Int = 10,
    val lcdInvert: Boolean = false,
    val gpsEnable: Boolean = true,
    val sbarClassic: Boolean = false,
    val guiClassic: Boolean = false,
    val totAlert: Int = 0,
    val eotAlert: Int = 0,
    val pwrUser: Int = 0,
    val pttOnePush: Boolean = false,
    val timeZoneIndex: Int = 40,
    val rawBytes: ByteArray = ByteArray(K10MemoryMap.SETTINGS_SIZE) { 0xFF.toByte() }
) {
    fun formattedTimeZone(): String {
        val h2 = timeZoneIndex - 24
        val sign = if (h2 < 0) "-" else "+"
        val a = abs(h2)
        return if ((a and 1) == 1) "UTC$sign${a / 2}:30" else "UTC$sign${a / 2}"
    }

    fun encode(): ByteArray {
        val out = if (rawBytes.size >= K10MemoryMap.SETTINGS_SIZE) {
            rawBytes.copyOf(K10MemoryMap.SETTINGS_SIZE)
        } else {
            ByteArray(K10MemoryMap.SETTINGS_SIZE) { 0xFF.toByte() }
        }

        out[0x001] = squelch.coerceIn(0, 9).toByte()
        out[0x002] = txTotMinutes.coerceIn(5, 179).toByte()
        out[0x004] = (((out[0x004].toInt() and 0xFF) and 0xFE) or (if (keyLock) 1 else 0)).toByte()
        out[0x005] = (if (voxEnable) 1 else 0).toByte()
        out[0x006] = voxLevel.coerceIn(0, 9).toByte()
        out[0x007] = micGain.coerceIn(0, 8).toByte()

        out[0x009] = channelDisplayMode.coerceIn(0, 3).toByte()
        out[0x00A] = (if (crossBand) 1 else 0).toByte()
        out[0x00B] = batterySave.coerceIn(0, 5).toByte()
        out[0x00C] = (if (dualWatch) 1 else 0).toByte()
        out[0x00D] = backlightSec.coerceIn(0, 61).toByte()
        out[0x00E] = (((out[0x00E].toInt() and 0xFF) and 0xFC) or (if (tailEliminate) 1 else 0) or (if (narrowFm) 2 else 0)).toByte()

        out[0x0A8] = ((if (keyBeep) 1 else 0) or ((keyMLong.coerceIn(0, 29) and 0x7F) shl 1)).toByte()
        out[0x0A9] = sideKey1Short.coerceIn(0, 29).toByte()
        out[0x0AA] = sideKey1Long.coerceIn(0, 29).toByte()
        out[0x0AB] = sideKey2Short.coerceIn(0, 29).toByte()
        out[0x0AC] = sideKey2Long.coerceIn(0, 29).toByte()
        out[0x0AD] = scanResumeRaw.coerceIn(0, 104).toByte()
        out[0x0AE] = autoKeyLockSteps.coerceIn(0, 40).toByte()
        out[0x0AF] = powerOnDisplay.coerceIn(0, 4).toByte()

        out[0x0C1] = rogerMode.coerceIn(0, 2).toByte()
        out[0x0C2] = rpSte.coerceIn(0, 10).toByte()
        out[0x0C3] = (if (mainVfoB) 1 else 0).toByte()

        for (i in 0 until 16) { out[0x0C8 + i] = 0; out[0x0D8 + i] = 0 }
        bootMsgLine1.take(15).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[0x0C8 + i] = b }
        bootMsgLine2.take(15).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[0x0D8 + i] = b }

        out[0x0E8] = (if (sideTone) 1 else 0).toByte()
        for (i in 0 until 16) { out[0x110 + i] = 0; out[0x120 + i] = 0 }
        dtmfUpCode.uppercase(Locale.US).take(15).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[0x110 + i] = b }
        dtmfDownCode.uppercase(Locale.US).take(15).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[0x120 + i] = b }

        out[0x150] = fLock.coerceIn(0, F_LOCK_NAMES.lastIndex).toByte()
        var d157 = out[0x157].toInt() and 0xFF
        d157 = if (liveDtmf) d157 or (1 shl 1) else d157 and (1 shl 1).inv()
        d157 = (d157 and (3 shl 2).inv()) or ((batteryText.coerceIn(0, 1) and 3) shl 2)
        d157 = if (micBar) d157 or (1 shl 4) else d157 and (1 shl 4).inv()
        d157 = (d157 and (3 shl 6).inv()) or ((backlightTxRx.coerceIn(0, 3) and 3) shl 6)
        out[0x157] = d157.toByte()

        out[0x158] = sideKey3Short.coerceIn(0, 29).toByte()
        out[0x159] = sideKey3Long.coerceIn(0, 29).toByte()
        out[0x15A] = ((lockScope.coerceIn(0, 3) and 0x7F) or (if (bleEnable) 0x80 else 0)).toByte()
        out[0x15C] = (((sleepMinutes.coerceIn(0, 120)) shl 1) or (if (rxTimer) 1 else 0)).toByte()
        val tmp = (if (lcdInvert) 0x01 else 0) or
            (if (gpsEnable) 0x00 else 0x02) or
            (if (sbarClassic) 0x04 else 0) or
            (if (guiClassic) 0x08 else 0)
        out[0x15D] = ((tmp shl 4) or (lcdContrast.coerceIn(1, 15) and 0x0F)).toByte()
        out[0x15E] = (((totAlert.coerceIn(0, 3) and 0x0F) shl 4) or (eotAlert.coerceIn(0, 3) and 0x0F)).toByte()
        val raw15F = out[0x15F].toInt() and 0xFF
        val low15F = (if (raw15F == 0xFF) 0 else (raw15F and 0x0E)) or (if (pttOnePush) 1 else 0)
        out[0x15F] = (((pwrUser.coerceIn(0, 2)) shl 4) or low15F).toByte()

        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is K10StockSettings) return false
        return squelch == other.squelch && txTotMinutes == other.txTotMinutes &&
            keyLock == other.keyLock && voxEnable == other.voxEnable &&
            voxLevel == other.voxLevel && micGain == other.micGain &&
            channelDisplayMode == other.channelDisplayMode && crossBand == other.crossBand &&
            batterySave == other.batterySave && dualWatch == other.dualWatch &&
            backlightSec == other.backlightSec && tailEliminate == other.tailEliminate &&
            narrowFm == other.narrowFm && keyBeep == other.keyBeep &&
            sideKey1Short == other.sideKey1Short && sideKey1Long == other.sideKey1Long &&
            sideKey2Short == other.sideKey2Short && sideKey2Long == other.sideKey2Long &&
            sideKey3Short == other.sideKey3Short && sideKey3Long == other.sideKey3Long &&
            mainVfoB == other.mainVfoB && bootMsgLine1 == other.bootMsgLine1 &&
            bootMsgLine2 == other.bootMsgLine2 && fLock == other.fLock &&
            bleEnable == other.bleEnable && gpsEnable == other.gpsEnable &&
            lcdContrast == other.lcdContrast && lcdInvert == other.lcdInvert &&
            timeZoneIndex == other.timeZoneIndex && sleepMinutes == other.sleepMinutes
    }

    override fun hashCode(): Int = squelch * 31 + mainVfoB.hashCode() + timeZoneIndex * 17

    companion object {
        val SIDE_KEY_NAMES = listOf(
            "None", "Flashlight", "Power", "Monitor", "Scan", "VOX",
            "FM Radio", "1750 Hz", "Lock Keypad", "VFO A/B", "VFO/MEM", "Mode",
            "RX Mode", "Main Only", "PTT", "Wide/Narrow", "Mute", "RxA",
            "RF Log", "BEAM", "Power High", "Remove Offset", "Fox Hunt", "Beacon",
            "Tone Call", "Spectrum", "GPS", "BLE", "APRS Beacon", "APRS History"
        )

        val F_LOCK_NAMES = listOf(
            "Default (144-148 / 430-440)",
            "FCC HAM (144-148 / 420-450)",
            "CA HAM (144-148 / 430-450)",
            "CE HAM (144-146 / 430-440)",
            "GB HAM (144-148 / 430-440)",
            "137-174 / 400-430",
            "137-174 / 400-438",
            "Disable All TX",
            "Unlock All TX"
        )

        fun decode(data: ByteArray, tzIndex: Int = 40): K10StockSettings {
            if (data.size < 0x160) return K10StockSettings()
            fun u8(off: Int) = data[off].toInt() and 0xFF
            val tmp = (u8(0x15D) ushr 4) and 0x0F
            val ctr = u8(0x15D) and 0x0F
            val offVal = u8(0x15C) ushr 1
            val up = data.readCString(0x110, 16)
            val dn = data.readCString(0x120, 16)
            return K10StockSettings(
                squelch = if (u8(0x001) < 10) u8(0x001) else 1,
                txTotMinutes = if (u8(0x002) in 5..179) u8(0x002) else 11,
                keyLock = (u8(0x004) and 1) != 0,
                voxEnable = u8(0x005) == 1,
                voxLevel = if (u8(0x006) < 10) u8(0x006) else 1,
                micGain = if (u8(0x007) < 9) u8(0x007) else 4,
                channelDisplayMode = if (u8(0x009) < 4) u8(0x009) else 0,
                crossBand = u8(0x00A) in 1..2,
                batterySave = if (u8(0x00B) < 6) u8(0x00B) else 4,
                dualWatch = u8(0x00C) in 1..3,
                backlightSec = if (u8(0x00D) < 62) u8(0x00D) else 12,
                tailEliminate = (u8(0x00E) and 1) != 0,
                narrowFm = ((u8(0x00E) ushr 1) and 1) != 0,
                keyBeep = (u8(0x0A8) and 1) != 0,
                keyMLong = (u8(0x0A8) ushr 1).takeIf { it < SIDE_KEY_NAMES.size } ?: 0,
                sideKey1Short = u8(0x0A9).takeIf { it < SIDE_KEY_NAMES.size } ?: 3,
                sideKey1Long = u8(0x0AA).takeIf { it < SIDE_KEY_NAMES.size } ?: 26,
                sideKey2Short = u8(0x0AB).takeIf { it < SIDE_KEY_NAMES.size } ?: 6,
                sideKey2Long = u8(0x0AC).takeIf { it < SIDE_KEY_NAMES.size } ?: 27,
                scanResumeRaw = if (u8(0x0AD) < 105) u8(0x0AD) else 14,
                autoKeyLockSteps = if (u8(0x0AE) < 41) u8(0x0AE) else 0,
                powerOnDisplay = if (u8(0x0AF) < 5) u8(0x0AF) else 3,
                rogerMode = if (u8(0x0C1) < 3) u8(0x0C1) else 0,
                rpSte = if (u8(0x0C2) < 11) u8(0x0C2) else 0,
                mainVfoB = u8(0x0C3) == 1,
                bootMsgLine1 = data.readCString(0x0C8, 16),
                bootMsgLine2 = data.readCString(0x0D8, 16),
                sideTone = u8(0x0E8) == 1,
                dtmfUpCode = up.ifEmpty { "12345" },
                dtmfDownCode = dn.ifEmpty { "54321" },
                fLock = u8(0x150).takeIf { it < F_LOCK_NAMES.size } ?: 0,
                liveDtmf = (u8(0x157) and (1 shl 1)) != 0,
                batteryText = min(1, (u8(0x157) ushr 2) and 3),
                micBar = (u8(0x157) and (1 shl 4)) != 0,
                backlightTxRx = (u8(0x157) ushr 6) and 3,
                sideKey3Short = u8(0x158).takeIf { it < SIDE_KEY_NAMES.size } ?: 28,
                sideKey3Long = u8(0x159).takeIf { it < SIDE_KEY_NAMES.size } ?: 29,
                bleEnable = u8(0x15A) != 0xFF && (u8(0x15A) and 0x80) != 0,
                lockScope = (u8(0x15A) and 0x7F).coerceIn(0, 3),
                sleepMinutes = if (offVal > 120) 60 else offVal,
                rxTimer = (u8(0x15C) and 1) != 0,
                lcdContrast = if (ctr in 1..15) ctr else 10,
                lcdInvert = (tmp and 0x01) != 0,
                gpsEnable = ((tmp ushr 1) and 0x01) == 0,
                sbarClassic = ((tmp ushr 2) and 0x01) != 0,
                guiClassic = ((tmp ushr 3) and 0x01) != 0,
                totAlert = ((u8(0x15E) ushr 4) and 0x0F).coerceIn(0, 3),
                eotAlert = (u8(0x15E) and 0x0F).coerceIn(0, 3),
                pwrUser = ((u8(0x15F) ushr 4) and 0x0F).coerceIn(0, 2),
                pttOnePush = u8(0x15F) != 0xFF && (u8(0x15F) and 1) != 0,
                timeZoneIndex = tzIndex.coerceIn(0, 52),
                rawBytes = data.copyOf(K10MemoryMap.SETTINGS_SIZE)
            )
        }
    }
}

data class K10AprsConfig(
    val callsign: String = "N0CALL",
    val ssid: Int = 7,
    val pathIndex: Int = 2,
    val intervalMin: Int = 0,
    val symTable: String = "/",
    val symCode: String = "[",
    val comment: String = "UV-K10 Pro",
    val fixedLat: Double = 0.0,
    val fixedLon: Double = 0.0
) {
    val path: String
        get() = when (pathIndex) {
            0 -> ""
            1 -> "WIDE1-1"
            else -> "WIDE1-1,WIDE2-1"
        }

    val fullCallsign: String
        get() {
            val c = callsign.trim().uppercase(Locale.US)
            return if (ssid > 0) "$c-$ssid" else c
        }

    fun encodePorted(): ByteArray {
        val out = ByteArray(75)
        callsign.uppercase(Locale.US).take(6).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[i] = b }
        out[7] = ssid.coerceIn(0, 15).toByte()
        out[8] = pathIndex.coerceIn(0, 2).toByte()
        out[9] = intervalMin.coerceIn(0, 255).toByte()
        out[10] = (symTable.firstOrNull()?.code ?: '/'.code).toByte()
        out[11] = (symCode.firstOrNull()?.code ?: '['.code).toByte()
        comment.take(43).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[12 + i] = b }
        if (fixedLat != 0.0 || fixedLon != 0.0) {
            formatLat(fixedLat).take(8).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[56 + i] = b }
            formatLon(fixedLon).take(9).toByteArray(StandardCharsets.UTF_8).forEachIndexed { i, b -> out[65 + i] = b }
        }
        return out
    }

    companion object {
        fun formatLat(lat: Double): String {
            val ns = if (lat >= 0) "N" else "S"
            val a = abs(lat)
            val d = floor(a).toInt()
            val m = (a - d) * 60.0
            return String.format(Locale.US, "%02d%05.2f%s", d, m, ns)
        }

        fun formatLon(lon: Double): String {
            val ew = if (lon >= 0) "E" else "W"
            val a = abs(lon)
            val d = floor(a).toInt()
            val m = (a - d) * 60.0
            return String.format(Locale.US, "%03d%05.2f%s", d, m, ew)
        }

        fun decodePorted(data: ByteArray): K10AprsConfig {
            if (data.size < 75) return K10AprsConfig()
            val c = data.readCString(0, 7).ifEmpty { "N0CALL" }
            val symT = if ((data[10].toInt() and 0xFF) in 0x20..0x7E) (data[10].toInt() and 0xFF).toChar().toString() else "/"
            val symC = if ((data[11].toInt() and 0xFF) in 0x20..0x7E) (data[11].toInt() and 0xFF).toChar().toString() else "["
            return K10AprsConfig(
                callsign = c,
                ssid = min(15, data[7].toInt() and 0xFF),
                pathIndex = min(2, data[8].toInt() and 0xFF),
                intervalMin = data[9].toInt() and 0xFF,
                symTable = symT,
                symCode = symC,
                comment = data.readCString(12, 44)
            )
        }
    }
}
