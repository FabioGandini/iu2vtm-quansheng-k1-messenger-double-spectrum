package io.github.f0c.k10bleplus.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * UV-K10 Pro ported firmware (F4HWN K10) BLE / serial protocol framing & command builders.
 * Service 0xFF12: Write Char FFF2, Notify Char FFF3.
 * Strictly ignores PhyPlus OTA service 5833FF01.
 */
object K10Protocol {
    val SERVICE_UUID: UUID = UUID.fromString("0000ff12-0000-1000-8000-00805f9b34fb")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
    val NOTIFY_CHAR_UUID: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    const val FORBIDDEN_OTA_PREFIX = "5833FF01"

    // Stock / shared commands
    const val CMD_HANDSHAKE = 0x02BC
    const val REP_HANDSHAKE = 0x02BD
    const val CMD_READ_FLASH = 0x02C3
    const val REP_READ_FLASH = 0x02C4
    const val CMD_WRITE_FLASH = 0x02C5
    const val REP_WRITE_FLASH = 0x02C6
    const val CMD_READ_RSSI = 0x02CF
    const val REP_READ_RSSI = 0x02D0
    const val CMD_READ_BATTERY = 0x02D1
    const val REP_READ_BATTERY = 0x02D2
    const val CMD_SEND_APRS = 0x02DD
    const val REP_SEND_APRS = 0x02DE
    const val IND_APRS_RX = 0x02E1
    const val CMD_REBOOT = 0x05DD

    // Extended F4HWN K10 commands
    const val CMD_APRS_CFG_WRITE = 0x07A0
    const val REP_APRS_CFG = 0x07A1
    const val CMD_APRS_CFG_READ = 0x07A2
    const val CMD_SLOT_ERASE = 0x07C0
    const val REP_SLOT_ERASE = 0x07C1
    const val CMD_SLOT_WRITE = 0x07C2
    const val REP_SLOT_WRITE = 0x07C3
    const val CMD_SLOT_VALIDATE = 0x07C4
    const val REP_SLOT_VALIDATE = 0x07C5
    const val CMD_SLOT_SWITCH = 0x07C6
    const val REP_SLOT_SWITCH = 0x07C7
    const val CMD_SLOT_INFO = 0x07C8
    const val REP_SLOT_INFO = 0x07C9
    const val CMD_LIVE_TUNE = 0x07D0
    const val REP_LIVE_TUNE = 0x07D1
    const val CMD_RELOAD_CFG = 0x07D2
    const val REP_RELOAD_CFG = 0x07D3
    const val CMD_SAT_PAGE = 0x07D4
    const val REP_SAT_PAGE = 0x07D5
    const val CMD_AUDIO = 0x07E0
    const val REP_AUDIO = 0x07E1
    const val IND_AUDIO_STATUS = 0x07E2
    const val CMD_HOOK = 0x07E4
    const val REP_HOOK = 0x07E5
    const val IND_ADPCM = 0x07E6

    const val DEFAULT_SESSION_ID: Long = 0x4B313050L // "K10P"
    const val MAX_FLASH_ADDR: Long = 0x1FF000L
    const val MAX_FLASH_CHUNK: Int = 128

    /** CRC-16/0x8408 (reflected, init 0xFFFF, final inverted) */
    fun crc16_8408(data: ByteArray): Int {
        var c = 0xFFFF
        for (b in data) {
            c = c xor (b.toInt() and 0xFF)
            repeat(8) {
                c = if ((c and 1) != 0) (c ushr 1) xor 0x8408 else c ushr 1
            }
        }
        return c.inv() and 0xFFFF
    }

    /** Standard IEEE CRC-32 */
    fun crc32(data: ByteArray): Long {
        var crc = 0xFFFF_FFFFL
        for (b in data) {
            crc = crc xor (b.toLong() and 0xFFL)
            repeat(8) {
                val mask = -(crc and 1L)
                crc = (crc ushr 1) xor (0xEDB8_8320L and mask)
            }
        }
        return (crc xor 0xFFFF_FFFFL) and 0xFFFF_FFFFL
    }

    /** Pack plaintext frame: AB CD | len(u16) | payload | crc16_8408(u16) | DC BA */
    fun packFrame(cmd: Int, body: ByteArray = ByteArray(0)): ByteArray {
        val payload = ByteArrayOutputStream(4 + body.size)
        payload.writeU16LE(cmd)
        payload.writeU16LE(body.size)
        payload.write(body)
        val payloadBytes = payload.toByteArray()

        val crc = crc16_8408(payloadBytes)
        val frame = ByteArrayOutputStream(8 + payloadBytes.size)
        frame.write(0xAB)
        frame.write(0xCD)
        frame.writeU16LE(payloadBytes.size)
        frame.write(payloadBytes)
        frame.writeU16LE(crc)
        frame.write(0xDC)
        frame.write(0xBA)
        return frame.toByteArray()
    }

    data class DecodedFrame(
        val cmd: Int,
        val declaredLength: Int,
        val body: ByteArray,
        val rawPayload: ByteArray
    )

    class StreamParser {
        private var buffer = ByteArray(0)

        fun reset() {
            buffer = ByteArray(0)
        }

        fun append(chunk: ByteArray): List<DecodedFrame> {
            val combined = ByteArray(buffer.size + chunk.size)
            System.arraycopy(buffer, 0, combined, 0, buffer.size)
            System.arraycopy(chunk, 0, combined, buffer.size, chunk.size)
            var buf = combined
            val frames = mutableListOf<DecodedFrame>()

            while (true) {
                val start = findHeader(buf)
                if (start < 0) {
                    buf = if (buf.size > 1) byteArrayOf(buf.last()) else buf
                    break
                }
                if (start > 0) {
                    buf = buf.copyOfRange(start, buf.size)
                }
                if (buf.size < 4) break
                val payloadLen = (buf[2].toInt() and 0xFF) or ((buf[3].toInt() and 0xFF) shl 8)
                if (payloadLen < 4 || payloadLen > 512) {
                    buf = buf.copyOfRange(2, buf.size)
                    continue
                }
                val totalLen = 8 + payloadLen
                if (buf.size < totalLen) break

                if ((buf[totalLen - 2].toInt() and 0xFF) != 0xDC || (buf[totalLen - 1].toInt() and 0xFF) != 0xBA) {
                    buf = buf.copyOfRange(2, buf.size)
                    continue
                }

                val payload = buf.copyOfRange(4, 4 + payloadLen)
                buf = buf.copyOfRange(totalLen, buf.size)

                val cmd = payload.readU16LE(0)
                val bodyLen = payload.readU16LE(2)
                val bodyEnd = min(payload.size, 4 + bodyLen)
                val body = if (payload.size > 4 && bodyEnd >= 4) payload.copyOfRange(4, bodyEnd) else ByteArray(0)
                frames.add(DecodedFrame(cmd, bodyLen, body, payload))
            }

            buffer = buf
            return frames
        }

        private fun findHeader(data: ByteArray): Int {
            for (i in 0 until data.size - 1) {
                if ((data[i].toInt() and 0xFF) == 0xAB && (data[i + 1].toInt() and 0xFF) == 0xCD) {
                    return i
                }
            }
            return -1
        }
    }

    // MARK: - Command Builders

    fun makeHandshake(
        session: Long = DEFAULT_SESSION_ID,
        utcSec: Long = System.currentTimeMillis() / 1000L,
        latDeg: Double? = null,
        lonDeg: Double? = null,
        altitudeMeters: Double? = null
    ): ByteArray {
        val body = ByteArrayOutputStream(24)
        body.writeU32LE(session)
        body.writeU32LE(utcSec)
        if (latDeg != null && lonDeg != null) {
            val ns = if (latDeg >= 0) 'N'.code else 'S'.code
            val ew = if (lonDeg >= 0) 'E'.code else 'W'.code
            val alt = max(0, (altitudeMeters ?: 0.0).roundToInt()).toLong()
            body.write(1)
            body.write(ns)
            body.write(ew)
            body.write(0)
            body.writeU32LE(toStockDDMM(abs(latDeg)))
            body.writeU32LE(toStockDDMM(abs(lonDeg)))
            body.writeU32LE(alt)
        } else {
            body.write(ByteArray(16))
        }
        return packFrame(CMD_HANDSHAKE, body.toByteArray())
    }

    fun makeReadFlash(address: Long, size: Int, session: Long = DEFAULT_SESSION_ID): ByteArray {
        val body = ByteArrayOutputStream(12)
        body.writeU32LE(address)
        body.writeU16LE(size)
        body.writeU16LE(0)
        body.writeU32LE(session)
        return packFrame(CMD_READ_FLASH, body.toByteArray())
    }

    fun makeWriteFlash(address: Long, data: ByteArray, flag: Int = 0, session: Long = DEFAULT_SESSION_ID): ByteArray {
        val body = ByteArrayOutputStream(12 + data.size)
        body.writeU32LE(address)
        body.writeU16LE(data.size)
        body.writeU16LE(flag)
        body.writeU32LE(session)
        body.write(data)
        return packFrame(CMD_WRITE_FLASH, body.toByteArray())
    }

    fun makeReadRSSI(): ByteArray = packFrame(CMD_READ_RSSI, ByteArray(4))

    fun makeReadBattery(): ByteArray = packFrame(CMD_READ_BATTERY, ByteArray(4))

    fun makeSendAprs(ax25Frame: ByteArray): ByteArray {
        val trimmed = if (ax25Frame.size > 128) ax25Frame.copyOfRange(0, 128) else ax25Frame
        val body = ByteArrayOutputStream(4 + trimmed.size)
        body.writeU16LE(trimmed.size)
        body.writeU16LE(0)
        body.write(trimmed)
        return packFrame(CMD_SEND_APRS, body.toByteArray())
    }

    fun makeReboot(): ByteArray = packFrame(CMD_REBOOT)

    fun makeLiveTune(
        rxHz: Long,
        txHz: Long = 0L,
        txCtcssTenths: Int = 0xFFFF,
        rxCtcssTenths: Int = 0xFFFF,
        noAck: Boolean = false,
        vfo: Int = 0xFF,
        modulation: Int = 0xFF,
        bandwidth: Int = 0xFF,
        squelch: Int? = null
    ): ByteArray {
        var flags = 0
        if (noAck) flags = flags or 0x01
        if (squelch != null) {
            flags = flags or ((min(max(squelch, 0), 9) + 1) shl 4)
        }
        val body = ByteArrayOutputStream(16)
        body.writeU32LE(rxHz)
        body.writeU32LE(txHz)
        body.writeU16LE(txCtcssTenths)
        body.writeU16LE(rxCtcssTenths)
        body.write(flags and 0xFF)
        body.write(vfo and 0xFF)
        body.write(modulation and 0xFF)
        body.write(bandwidth and 0xFF)
        return packFrame(CMD_LIVE_TUNE, body.toByteArray())
    }

    data class SatTrackPoint(val east: Byte, val north: Byte, val km: Int)

    fun makeSatPage(
        flags: Int,
        aosMs: Long,
        losMs: Long,
        down10Hz: Long,
        up10Hz: Long,
        name: String,
        points: List<SatTrackPoint>
    ): ByteArray {
        val pts = points.take(24)
        val body = ByteArrayOutputStream(28 + pts.size * 4)
        body.write(flags and 0xFF)
        body.write(pts.size and 0xFF)
        body.write(0)
        body.write(0)
        body.writeU32LE(max(0L, aosMs / 1000L))
        body.writeU32LE(max(0L, losMs / 1000L))
        body.writeU32LE(down10Hz)
        body.writeU32LE(up10Hz)
        val nBytes = name.uppercase(java.util.Locale.US).toByteArray(StandardCharsets.UTF_8)
        for (i in 0 until 8) body.write(if (i < nBytes.size) nBytes[i].toInt() and 0xFF else 0)
        for (p in pts) {
            body.write(p.east.toInt() and 0xFF)
            body.write(p.north.toInt() and 0xFF)
            body.writeU16LE(p.km)
        }
        return packFrame(CMD_SAT_PAGE, body.toByteArray())
    }

    fun makeReloadConfig(): ByteArray = packFrame(CMD_RELOAD_CFG)

    fun makeReadAprsConfig(): ByteArray = packFrame(CMD_APRS_CFG_READ)

    fun makeWriteAprsConfig(payload: ByteArray, session: Long = DEFAULT_SESSION_ID): ByteArray {
        val body = ByteArrayOutputStream(4 + payload.size)
        body.writeU32LE(session)
        body.write(payload)
        return packFrame(CMD_APRS_CFG_WRITE, body.toByteArray())
    }

    fun makeAudioCommand(op: Int): ByteArray = packFrame(CMD_AUDIO, byteArrayOf((op and 0xFF).toByte(), 0))

    fun makeHookCommand(body: ByteArray): ByteArray = packFrame(CMD_HOOK, body)

    private fun toStockDDMM(absDeg: Double): Long {
        val d = floor(absDeg)
        val m = (absDeg - d) * 60.0
        val value = d * 1_000_000.0 + m * 10_000.0
        return max(0L, Math.round(value))
    }
}

data class K10AudioReply(
    val status: Int,
    val on: Boolean,
    val capturing: Boolean,
    val dropped: Int,
    val sent: Int,
    val hooked: Boolean
) {
    companion object {
        fun decode(b: ByteArray): K10AudioReply? {
            if (b.size < 10) return null
            return K10AudioReply(
                status = b[0].toInt() and 0xFF,
                on = (b[1].toInt() and 0xFF) != 0,
                capturing = (b[2].toInt() and 0xFF) != 0,
                dropped = b.readU16LE(5),
                sent = b.readU16LE(7),
                hooked = (b[9].toInt() and 0xFF) != 0
            )
        }
    }
}

data class K10HookReply(
    val status: Int,
    val hooked: Boolean,
    val lastResult: Int,
    val runs: Int,
    val staged: Int
) {
    companion object {
        fun decode(b: ByteArray): K10HookReply? {
            if (b.size < 6) return null
            return K10HookReply(
                status = b[0].toInt() and 0xFF,
                hooked = (b[1].toInt() and 0xFF) != 0,
                lastResult = b[2].toInt() and 0xFF,
                runs = b[3].toInt() and 0xFF,
                staged = b.readU16LE(4)
            )
        }
    }
}

// MARK: - Little-endian helpers

fun ByteArrayOutputStream.writeU16LE(v: Int) {
    write(v and 0xFF)
    write((v ushr 8) and 0xFF)
}

fun ByteArrayOutputStream.writeU32LE(v: Long) {
    write((v and 0xFFL).toInt())
    write(((v ushr 8) and 0xFFL).toInt())
    write(((v ushr 16) and 0xFFL).toInt())
    write(((v ushr 24) and 0xFFL).toInt())
}

fun ByteArray.readU16LE(offset: Int): Int {
    if (offset < 0 || offset + 2 > size) return 0
    return (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)
}

fun ByteArray.readS16LE(offset: Int): Int {
    val u = readU16LE(offset)
    return if (u >= 0x8000) u - 0x10000 else u
}

fun ByteArray.readU32LE(offset: Int): Long {
    if (offset < 0 || offset + 4 > size) return 0L
    return (this[offset].toLong() and 0xFFL) or
        ((this[offset + 1].toLong() and 0xFFL) shl 8) or
        ((this[offset + 2].toLong() and 0xFFL) shl 16) or
        ((this[offset + 3].toLong() and 0xFFL) shl 24)
}

fun ByteArray.readCString(offset: Int, maxLength: Int): String {
    if (offset < 0 || offset >= size) return ""
    val end = min(size, offset + maxLength)
    val out = ByteArrayOutputStream()
    for (i in offset until end) {
        val b = this[i].toInt() and 0xFF
        if (b == 0 || b == 0xFF) break
        out.write(b)
    }
    return String(out.toByteArray(), StandardCharsets.UTF_8)
}
