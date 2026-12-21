package io.github.f0c.k10bleplus

import io.github.f0c.k10bleplus.audio.K10AudioEngine
import io.github.f0c.k10bleplus.audio.SstvDecoder
import io.github.f0c.k10bleplus.audio.SstvImage
import io.github.f0c.k10bleplus.audio.SstvMode
import io.github.f0c.k10bleplus.protocol.AprsDirection
import io.github.f0c.k10bleplus.protocol.AprsPacketType
import io.github.f0c.k10bleplus.protocol.Ax25Aprs
import io.github.f0c.k10bleplus.protocol.K10AprsConfig
import io.github.f0c.k10bleplus.protocol.K10Bandwidth
import io.github.f0c.k10bleplus.protocol.K10Channel
import io.github.f0c.k10bleplus.protocol.K10Modulation
import io.github.f0c.k10bleplus.protocol.K10OffsetDirection
import io.github.f0c.k10bleplus.protocol.K10Protocol
import io.github.f0c.k10bleplus.protocol.K10StockSettings
import io.github.f0c.k10bleplus.protocol.K10TxPower
import io.github.f0c.k10bleplus.protocol.ModuleHook
import io.github.f0c.k10bleplus.protocol.readU16LE
import io.github.f0c.k10bleplus.protocol.readU32LE
import io.github.f0c.k10bleplus.sat.AmsatStatus
import io.github.f0c.k10bleplus.sat.PassQuality
import io.github.f0c.k10bleplus.sat.SatelliteEngine
import io.github.f0c.k10bleplus.sat.SatellitePass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-JVM JUnit 4 tests for K10 BLE Plus protocol, memory layouts, APRS, ADPCM, SSTV, AMSAT & SGP4.
 */
class K10CoreUnitTest {

    @Test
    fun testProtocolWrapAndFragmentedParse() {
        val frame = K10Protocol.makeLiveTune(
            rxHz = 145_800_000L,
            txHz = 145_990_000L,
            txCtcssTenths = 670,
            noAck = false,
            squelch = 0
        )
        val parser = K10Protocol.StreamParser()
        val decoded = mutableListOf<K10Protocol.DecodedFrame>()
        var off = 0
        while (off < frame.size) {
            val end = minOf(off + 7, frame.size)
            decoded.addAll(parser.append(frame.copyOfRange(off, end)))
            off = end
        }
        assertEquals(1, decoded.size)
        assertEquals(K10Protocol.CMD_LIVE_TUNE, decoded[0].cmd)
        assertEquals(145_800_000L, decoded[0].body.readU32LE(0))
        assertEquals(145_990_000L, decoded[0].body.readU32LE(4))
        assertEquals(670, decoded[0].body.readU16LE(8))
        assertEquals(0x10, decoded[0].body[12].toInt() and 0xFF)
    }

    @Test
    fun testSatPageFrameFormat() {
        val pts = List(24) { i -> K10Protocol.SatTrackPoint((i - 12).toByte(), (12 - i).toByte(), 850 + i * 10) }
        val frame = K10Protocol.makeSatPage(
            flags = 4,
            aosMs = 1_750_000_000_000L,
            losMs = 1_750_000_600_000L,
            down10Hz = 14_580_000L,
            up10Hz = 0L,
            name = "ISS-SSTV",
            points = pts
        )
        val parsed = K10Protocol.StreamParser().append(frame)
        assertEquals(1, parsed.size)
        assertEquals(K10Protocol.CMD_SAT_PAGE, parsed[0].cmd)
        assertEquals(28 + 24 * 4, parsed[0].body.size)
        assertEquals(4, parsed[0].body[0].toInt() and 0xFF)
        assertEquals(24, parsed[0].body[1].toInt() and 0xFF)
        assertEquals(14_580_000L, parsed[0].body.readU32LE(12))
    }

    @Test
    fun testModuleHookIntegrity() {
        assertEquals(240, ModuleHook.image.size)
        assertEquals(0x29400L, ModuleHook.ADDRESS)
        val crc = CRC32()
        crc.update(ModuleHook.image)
        assertEquals(ModuleHook.CRC32, crc.value)
    }

    @Test
    fun testChannelEncodeDecodeRoundtrip() {
        val ch = K10Channel(
            index = 5,
            rxFreq10Hz = K10Channel.fromMHz(145.82500),
            txOffset10Hz = 0L,
            offsetDir = K10OffsetDirection.NONE,
            txPower = K10TxPower.HIGH,
            bandwidth = K10Bandwidth.WIDE,
            modulation = K10Modulation.FM,
            rxCtcssTenths = 0,
            txCtcssTenths = 670,
            busyLock = true,
            txLock = false,
            name = "ISS-APRS"
        )
        val decoded = K10Channel.decode(5, ch.encode(), ch.encodeName(), ch.attrWord)
        assertFalse(decoded.isEmpty)
        assertEquals("ISS-APRS", decoded.name)
        assertEquals(145.82500, decoded.rxFreqMHz, 0.00002)
        assertEquals(670, decoded.txCtcssTenths)
        assertEquals(K10TxPower.HIGH, decoded.txPower)
        assertEquals(K10Bandwidth.WIDE, decoded.bandwidth)
        assertTrue(decoded.busyLock)
    }

    @Test
    fun testStockSettingsAndAprsConfigRoundtrip() {
        val s = K10StockSettings(squelch = 4, dualWatch = true, crossBand = false, mainVfoB = true, timeZoneIndex = 40)
        val s2 = K10StockSettings.decode(s.encode(), 40)
        assertEquals(4, s2.squelch)
        assertTrue(s2.dualWatch)
        assertTrue(s2.mainVfoB)
        assertEquals(40, s2.timeZoneIndex)

        val cfg = K10AprsConfig(callsign = "BG4XXX", ssid = 7, pathIndex = 2, comment = "K10 Pro")
        val cfg2 = K10AprsConfig.decodePorted(cfg.encodePorted())
        assertEquals("BG4XXX", cfg2.callsign)
        assertEquals(7, cfg2.ssid)
        assertEquals("BG4XXX-7", cfg2.fullCallsign)
    }

    @Test
    fun testAx25PositionAndMessageRoundtrip() {
        val posInfo = Ax25Aprs.buildPositionInfo(31.2304, 121.4737, "/", "[", "Shanghai K10")
        val ax25Pos = Ax25Aprs.encodeAX25("BG4XXX-7", Ax25Aprs.DEFAULT_DEST, "WIDE1-1,WIDE2-1", posInfo)
        val pkt = Ax25Aprs.decodeAX25(ax25Pos, AprsDirection.RX)
        assertNotNull(pkt)
        assertEquals("BG4XXX-7", pkt!!.source)
        assertEquals(AprsPacketType.POSITION, pkt.type)
        assertEquals(31.2304, pkt.latitude!!, 0.002)
        assertEquals(121.4737, pkt.longitude!!, 0.002)

        val msgInfo = Ax25Aprs.buildMessageInfo("BG4YYY-9", "Hello K10", "42")
        val ax25Msg = Ax25Aprs.encodeAX25("BG4XXX-7", Ax25Aprs.DEFAULT_DEST, "WIDE1-1", msgInfo)
        val msgPkt = Ax25Aprs.decodeAX25(ax25Msg, AprsDirection.TX)
        assertNotNull(msgPkt)
        assertEquals(AprsPacketType.MESSAGE, msgPkt!!.type)
        assertEquals("BG4YYY-9", msgPkt.messageTo)
        assertEquals("Hello K10", msgPkt.messageText)
        assertEquals("42", msgPkt.messageId)
    }

    @Test
    fun testAdpcmAndLegacy12BitDecode() {
        val body = ByteArray(5 + K10AudioEngine.ADPCM_SAMPLES / 2)
        body[0] = 17
        body[1] = 1
        body[2] = 0x00
        body[3] = 0x01
        body[4] = 10
        val res = K10AudioEngine.decodeAdpcm(body)
        assertNotNull(res)
        assertEquals(17, res!!.first)
        assertTrue(res.second)
        assertEquals(K10AudioEngine.ADPCM_SAMPLES, res.third.size)

        val legacy = ByteArray(182)
        legacy[0] = 0xC0.toByte()
        val pcm12 = K10AudioEngine.decodeLegacy12Bit(legacy)
        assertNotNull(pcm12)
        assertEquals(120, pcm12!!.size)
    }

    @Test
    fun testSstvRobot36VisDecode() {
        val sr = K10AudioEngine.SAMPLE_RATE
        val pcmList = ArrayList<Short>(200_000)
        var phase = 0.0
        fun emitTone(freqHz: Double, durationSec: Double) {
            val n = (durationSec * sr).roundToInt()
            val step = 2.0 * PI * freqHz / sr
            for (i in 0 until n) {
                pcmList.add((sin(phase) * 20000.0).roundToInt().toShort())
                phase += step
            }
        }
        emitTone(1500.0, 0.25)
        emitTone(1900.0, 0.300)
        emitTone(1200.0, 0.010)
        emitTone(1900.0, 0.300)
        emitTone(1200.0, 0.030)
        val vis = 8
        var ones = 0
        for (bit in 0 until 7) {
            val b = (vis ushr bit) and 1
            if (b == 1) ones++
            emitTone(if (b == 1) 1100.0 else 1300.0, 0.030)
        }
        emitTone(if ((ones and 1) == 1) 1100.0 else 1300.0, 0.030)
        emitTone(1200.0, 0.030)

        for (line in 0 until 40) {
            emitTone(1200.0, 0.009)
            emitTone(1500.0, 0.003)
            emitTone(1900.0, 0.088)
            emitTone(if ((line and 1) == 0) 1500.0 else 2300.0, 0.0045)
            emitTone(1900.0, 0.0015)
            emitTone(1900.0, 0.044)
        }
        emitTone(1500.0, 0.2)

        val pcm = ShortArray(pcmList.size) { pcmList[it] }
        val decoded = mutableListOf<SstvImage>()
        val dec = SstvDecoder(sr, SstvMode.all)
        dec.onFinish = { decoded.add(it) }
        dec.feed(pcm)
        dec.finish()

        assertEquals(1, decoded.size)
        assertEquals("Robot 36", decoded[0].mode.name)
        assertTrue(decoded[0].lines >= 30)
    }

    @Test
    fun testAmsatHtmlParser() {
        val sampleHtml = """
            <table>
              <tr><td align="right"><a href="#">ISS_[FM]</a></td><td bgcolor="#648fff">Heard</td></tr>
              <tr><td align="right"><a href="#">SO-50_[FM]</a></td><td bgcolor="#ffb000">Beacon</td></tr>
              <tr><td align="right"><a href="#">AO-91_[FM]</a></td><td bgcolor="#dc267f">Not heard</td></tr>
            </table>
        """.trimIndent()
        val rows = AmsatStatus.resolve(AmsatStatus.parse(sampleHtml))
        assertEquals(3, rows.size)
        assertEquals(25544, rows[0].norad)
        assertEquals(AmsatStatus.State.ACTIVE, rows[0].state)
        assertEquals(27607, rows[1].norad)
        assertEquals(AmsatStatus.State.BEACON, rows[1].state)
        assertEquals(43017, rows[2].norad)
        assertEquals(AmsatStatus.State.NOT_HEARD, rows[2].state)
    }

    @Test
    fun testSatelliteLookAngleAndPassQuality() {
        val iss = SatelliteEngine.defaultCatalog.first { it.noradId == 25544 }.copy(
            tle1 = "1 25544U 98067A   25120.50000000  .00016717  00000-0  29850-3 0  9995",
            tle2 = "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.49815350450001"
        )
        val t0 = 1_745_971_200_000L
        val la = SatelliteEngine.lookAngle(iss, t0, 31.2304, 121.4737)
        assertNotNull(la)
        assertTrue(la!!.rangeKm > 300.0 && la.rangeKm < 20000.0)
        val dl = la.dopplerDownlinkMHz(iss.downlinkMHz)
        assertTrue(abs(dl - iss.downlinkMHz) < 0.01)

        val pass = SatellitePass(
            satellite = iss,
            aosMs = t0,
            tcaMs = t0 + 300_000L,
            losMs = t0 + 600_000L,
            maxElevationDeg = 55.0,
            aosAzimuthDeg = 210.0,
            losAzimuthDeg = 35.0,
            trackPoints = emptyList()
        )
        val q = PassQuality.rate(pass, 31.2304, 121.4737)
        assertNotNull(q.grade)
    }
}
