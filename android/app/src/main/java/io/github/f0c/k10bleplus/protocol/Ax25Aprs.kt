package io.github.f0c.k10bleplus.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class AprsPacketType(val label: String) {
    POSITION("POS"),
    MESSAGE("MSG"),
    WEATHER("WX"),
    OBJECT("OBJ"),
    STATUS("STAT"),
    OTHER("RAW")
}

enum class AprsDirection(val label: String) {
    RX("RX"),
    TX("TX"),
    NET("IS")
}

data class AprsPacket(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val direction: AprsDirection,
    val source: String,
    val destination: String,
    val path: String,
    val info: String,
    val type: AprsPacketType,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val symbolTable: String? = null,
    val symbolCode: String? = null,
    val comment: String = "",
    val messageTo: String? = null,
    val messageText: String? = null,
    val messageId: String? = null,
    val objectName: String? = null
) {
    val mapDisplayName: String get() = objectName?.takeIf { it.isNotEmpty() } ?: source
    val tnc2Line: String
        get() = if (path.isEmpty()) "$source>$destination:$info" else "$source>$destination,$path:$info"
}

object Ax25Aprs {
    const val DEFAULT_DEST = "APK10A"

    fun decodeAX25(frame: ByteArray, direction: AprsDirection = AprsDirection.RX): AprsPacket? {
        if (frame.size < 16) return null
        val dst = decodeAddress(frame, 0)
        val src = decodeAddress(frame, 7)
        var pos = 14
        val digis = mutableListOf<String>()
        if ((frame[13].toInt() and 0x01) == 0) {
            while (pos + 7 <= frame.size) {
                val d = decodeAddress(frame, pos)
                val repeated = (frame[pos + 6].toInt() and 0x80) != 0
                digis.add(if (repeated) "$d*" else d)
                val isLast = (frame[pos + 6].toInt() and 0x01) != 0
                pos += 7
                if (isLast) break
            }
        }
        pos += 2 // Control (0x03) + PID (0xF0)
        if (pos > frame.size) return null
        val sb = StringBuilder(frame.size - pos)
        for (i in pos until frame.size) {
            val b = frame[i].toInt() and 0xFF
            sb.append(if (b in 32..126) b.toChar() else '.')
        }
        return parseAprsInfo(src, dst, digis.joinToString(","), sb.toString(), direction)
    }

    fun parseTnc2Line(line: String, direction: AprsDirection = AprsDirection.NET): AprsPacket? {
        if (line.startsWith("#")) return null
        val gt = line.indexOf('>')
        val colon = line.indexOf(':')
        if (gt <= 0 || colon <= gt) return null
        val src = line.substring(0, gt).trim()
        val header = line.substring(gt + 1, colon)
        val comma = header.indexOf(',')
        val dst = if (comma >= 0) header.substring(0, comma) else header
        val path = if (comma >= 0) header.substring(comma + 1) else ""
        val info = line.substring(colon + 1)
        if (info.isEmpty()) return null
        return parseAprsInfo(src, dst, path, info, direction)
    }

    fun encodeAX25(
        source: String,
        destination: String = DEFAULT_DEST,
        path: String = "WIDE1-1,WIDE2-1",
        info: String
    ): ByteArray {
        val digis = path.split(",")
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .take(4)
        val out = ByteArrayOutputStream()
        out.write(encodeAddress(destination, isLast = false))
        out.write(encodeAddress(source, isLast = digis.isEmpty()))
        digis.forEachIndexed { idx, digi ->
            out.write(encodeAddress(digi, isLast = idx == digis.lastIndex))
        }
        out.write(0x03)
        out.write(0xF0)
        out.write(info.toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }

    fun buildPositionInfo(
        lat: Double,
        lon: Double,
        symbolTable: String = "/",
        symbolCode: String = "[",
        comment: String = ""
    ): String {
        val latStr = K10AprsConfig.formatLat(lat)
        val lonStr = K10AprsConfig.formatLon(lon)
        val tbl = symbolTable.take(1).ifEmpty { "/" }
        val code = symbolCode.take(1).ifEmpty { "[" }
        return "!$latStr$tbl$lonStr$code$comment"
    }

    fun buildMessageInfo(to: String, text: String, msgId: String? = null): String {
        val padded = to.uppercase(Locale.US).take(9).padEnd(9, ' ')
        val clean = text.replace("{", "(").replace("|", "/").replace("~", "-")
        return if (!msgId.isNullOrEmpty()) ":$padded:$clean{${msgId.take(5)}" else ":$padded:$clean"
    }

    private data class ParsedPos(val lat: Double, val lon: Double, val tbl: String, val code: String, val rest: String)

    fun parseAprsInfo(
        source: String,
        destination: String,
        path: String,
        info: String,
        direction: AprsDirection = AprsDirection.RX
    ): AprsPacket {
        if (info.isEmpty()) {
            return AprsPacket(direction = direction, source = source, destination = destination, path = path, info = info, type = AprsPacketType.OTHER)
        }
        var type = AprsPacketType.OTHER
        var lat: Double? = null
        var lon: Double? = null
        var tbl: String? = null
        var code: String? = null
        var comment = info
        var msgTo: String? = null
        var msgText: String? = null
        var msgId: String? = null
        var objName: String? = null

        when (info[0]) {
            '!', '=' -> {
                type = AprsPacketType.POSITION
                val body = info.substring(1)
                val p = parseUncompressedPos(body) ?: parseCompressedPos(body)
                if (p != null) { lat = p.lat; lon = p.lon; tbl = p.tbl; code = p.code; comment = p.rest }
            }
            '/', '@' -> {
                type = AprsPacketType.POSITION
                if (info.length > 8) {
                    val body = info.substring(8)
                    val p = parseUncompressedPos(body) ?: parseCompressedPos(body)
                    if (p != null) { lat = p.lat; lon = p.lon; tbl = p.tbl; code = p.code; comment = p.rest }
                }
            }
            '`', '\'' -> {
                type = AprsPacketType.POSITION
                val p = parseMicE(destination, info)
                if (p != null) { lat = p.lat; lon = p.lon; tbl = p.tbl; code = p.code; comment = p.rest }
            }
            ';' -> {
                type = AprsPacketType.OBJECT
                if (info.length > 18) {
                    objName = info.substring(1, 10).trim().ifEmpty { null }
                    val body = info.substring(18)
                    val p = parseUncompressedPos(body) ?: parseCompressedPos(body)
                    if (p != null) { lat = p.lat; lon = p.lon; tbl = p.tbl; code = p.code; comment = p.rest }
                }
            }
            ')' -> {
                type = AprsPacketType.OBJECT
                val sep = info.indexOfAny(charArrayOf('!', '_'), startIndex = 1)
                if (sep > 1) {
                    objName = info.substring(1, sep).trim().ifEmpty { null }
                    val body = info.substring(sep + 1)
                    val p = parseUncompressedPos(body) ?: parseCompressedPos(body)
                    if (p != null) { lat = p.lat; lon = p.lon; tbl = p.tbl; code = p.code; comment = p.rest }
                }
            }
            ':' -> {
                type = AprsPacketType.MESSAGE
                if (info.length >= 11 && info[10] == ':') {
                    msgTo = info.substring(1, 10).trim()
                    val payload = info.substring(11)
                    val brace = payload.lastIndexOf('{')
                    if (brace >= 0) {
                        msgText = payload.substring(0, brace)
                        msgId = payload.substring(brace + 1)
                    } else {
                        msgText = payload
                    }
                    comment = msgText
                }
            }
            '>' -> {
                type = AprsPacketType.STATUS
                comment = info.substring(1)
            }
            '_' -> type = AprsPacketType.WEATHER
        }

        return AprsPacket(
            direction = direction,
            source = source,
            destination = destination,
            path = path,
            info = info,
            type = type,
            latitude = lat,
            longitude = lon,
            symbolTable = tbl,
            symbolCode = code,
            comment = comment,
            messageTo = msgTo,
            messageText = msgText,
            messageId = msgId,
            objectName = objName
        )
    }

    private fun decodeAddress(data: ByteArray, offset: Int): String {
        val sb = StringBuilder(6)
        for (i in 0 until 6) {
            val ch = ((data[offset + i].toInt() and 0xFF) ushr 1).toChar()
            if (ch != ' ') sb.append(ch)
        }
        val ssid = ((data[offset + 6].toInt() and 0xFF) ushr 1) and 0x0F
        return if (ssid > 0) "$sb-$ssid" else sb.toString()
    }

    private fun encodeAddress(text: String, isLast: Boolean): ByteArray {
        val parts = text.uppercase(Locale.US).split("-", limit = 2)
        val call = parts[0]
        val ssid = if (parts.size > 1) (parts[1].toIntOrNull() ?: 0) and 0x0F else 0
        val out = ByteArray(7)
        for (i in 0 until 6) {
            val c = if (i < call.length) call[i].code else 0x20
            out[i] = ((c shl 1) and 0xFE).toByte()
        }
        out[6] = (0x60 or (ssid shl 1) or (if (isLast) 0x01 else 0x00)).toByte()
        return out
    }

    private fun parseUncompressedPos(s: String): ParsedPos? {
        if (s.length < 19) return null
        if (s[4] != '.' || (s[7] != 'N' && s[7] != 'S') || s[14] != '.' || (s[17] != 'E' && s[17] != 'W')) return null
        val latStr = s.substring(0, 7).replace(' ', '0')
        val lonStr = s.substring(9, 17).replace(' ', '0')
        val latDeg = latStr.substring(0, 2).toDoubleOrNull() ?: return null
        val latMin = latStr.substring(2).toDoubleOrNull() ?: return null
        val lonDeg = lonStr.substring(0, 3).toDoubleOrNull() ?: return null
        val lonMin = lonStr.substring(3).toDoubleOrNull() ?: return null
        var lat = latDeg + latMin / 60.0
        var lon = lonDeg + lonMin / 60.0
        if (s[7] == 'S') lat = -lat
        if (s[17] == 'W') lon = -lon
        val rest = if (s.length > 19) s.substring(19) else ""
        return ParsedPos(lat, lon, s[8].toString(), s[18].toString(), rest)
    }

    private fun parseCompressedPos(s: String): ParsedPos? {
        val bytes = s.toByteArray(StandardCharsets.US_ASCII)
        if (bytes.size < 13) return null
        val t = bytes[0].toInt() and 0xFF
        val validTbl = (t == 47 || t == 92 || t in 65..90 || t in 97..106)
        if (!validTbl) return null
        for (i in 1..8) {
            val b = bytes[i].toInt() and 0xFF
            if (b < 33 || b > 123) return null
        }
        val y = (bytes[1] - 33) * 753571 + (bytes[2] - 33) * 8281 + (bytes[3] - 33) * 91 + (bytes[4] - 33)
        val x = (bytes[5] - 33) * 753571 + (bytes[6] - 33) * 8281 + (bytes[7] - 33) * 91 + (bytes[8] - 33)
        val lat = 90.0 - y / 380926.0
        val lon = -180.0 + x / 190463.0
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return null
        val tbl = if (t in 97..106) (t - 97 + 48).toChar().toString() else t.toChar().toString()
        val code = (bytes[9].toInt() and 0xFF).toChar().toString()
        val rest = if (s.length > 13) s.substring(13) else ""
        return ParsedPos(lat, lon, tbl, code, rest)
    }

    private fun parseMicE(destination: String, info: String): ParsedPos? {
        val dst = destination.uppercase(Locale.US).take(6)
        val inf = info.toByteArray(StandardCharsets.US_ASCII)
        if (dst.length < 6 || inf.size < 9) return null
        val d = IntArray(6)
        for (i in 0 until 6) {
            val c = dst[i]
            val v = c.code
            d[i] = when {
                v in 48..57 -> v - 48
                v in 65..74 -> v - 65
                v in 80..89 -> v - 80
                c == 'K' || c == 'L' || c == 'Z' || c == ' ' -> 0
                else -> return null
            }
        }
        val north = dst[3].code >= 80
        val lon100 = dst[4].code >= 80
        val west = dst[5].code >= 80
        val latDeg = (d[0] * 10 + d[1]).toDouble()
        val latMin = (d[2] * 10 + d[3]) + (d[4] * 10 + d[5]) / 100.0
        val lat = (latDeg + latMin / 60.0) * (if (north) 1.0 else -1.0)

        var deg = (inf[1].toInt() and 0xFF) - 28
        if (lon100) deg += 100
        if (deg in 180..189) deg -= 80 else if (deg in 190..199) deg -= 190
        var minVal = (inf[2].toInt() and 0xFF) - 28
        if (minVal >= 60) minVal -= 60
        val hun = (inf[3].toInt() and 0xFF) - 28
        val lon = (deg + (minVal + hun / 100.0) / 60.0) * (if (west) -1.0 else 1.0)
        val code = (inf[7].toInt() and 0xFF).toChar().toString()
        val tbl = (inf[8].toInt() and 0xFF).toChar().toString()
        val rest = if (info.length > 9) info.substring(9) else ""
        return ParsedPos(lat, lon, tbl, code, rest)
    }
}
