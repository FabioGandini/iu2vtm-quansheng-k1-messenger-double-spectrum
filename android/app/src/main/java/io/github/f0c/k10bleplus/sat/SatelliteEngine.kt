package io.github.f0c.k10bleplus.sat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class AmateurSatellite(
    val id: String,
    val noradId: Int,
    val name: String,
    val mode: String,
    val downlinkMHz: Double,
    val uplinkMHz: Double,
    val toneHz: Double? = null,
    val tle1: String = "",
    val tle2: String = ""
) {
    val isReceiveOnly: Boolean get() = uplinkMHz <= 0.0
    val isSstv: Boolean get() = mode.uppercase(Locale.US).contains("SSTV")
    val shortName: String
        get() {
            val base = satelliteName.substringBefore(" (")
            return base.filter { it.isLetterOrDigit() || it == '-' }
        }

    val satelliteName: String
        get() = when (noradId) {
            25544 -> "ISS (ZARYA)"
            57172 -> "UMKA-1 (RS40S)"
            59112 -> "SONATE-2"
            27607 -> "SO-50 (SaudiSat-1C)"
            43017 -> "AO-91 (RadFxSat)"
            43678 -> "PO-101 (Diwata-2B)"
            40908 -> "LilacSat-2 (CAS-3H)"
            else -> name
        }

    val channelLabel: String
        get() = when (id) {
            "iss-fm" -> "FM (437.800 / 145.990)"
            "iss-aprs" -> "APRS (437.825)"
            "iss-sstv-u" -> "SSTV (437.550)"
            else -> "$mode (${String.format(Locale.US, "%.3f", downlinkMHz)})"
        }
}

data class SatelliteLookAngle(
    val azimuthDeg: Double,
    val elevationDeg: Double,
    val rangeKm: Double,
    val rangeRateKmS: Double
) {
    fun dopplerDownlinkMHz(nominalMHz: Double): Double = nominalMHz * (1.0 - rangeRateKmS / 299_792.458)
    fun dopplerUplinkMHz(nominalMHz: Double): Double = nominalMHz / (1.0 - rangeRateKmS / 299_792.458)
}

data class SkyPoint(val azDeg: Double, val elDeg: Double)

data class SatellitePass(
    val satellite: AmateurSatellite,
    val aosMs: Long,
    val tcaMs: Long,
    val losMs: Long,
    val maxElevationDeg: Double,
    val aosAzimuthDeg: Double,
    val losAzimuthDeg: Double,
    val trackPoints: List<SkyPoint>
) {
    val id: String get() = "${satellite.noradId}-${(tcaMs / 600_000.0).roundToLong()}"
    val durationSec: Int get() = ((losMs - aosMs) / 1000L).toInt()
    val isActiveNow: Boolean
        get() {
            val now = System.currentTimeMillis()
            return now in aosMs..losMs
        }
}

/**
 * Pure-Kotlin J2-perturbed Keplerian orbital propagator + CelesTrak TLE fetcher
 * for amateur radio LEO satellites (mirrors K10 BLE Plus catalog & pass prediction).
 */
object SatelliteEngine {
    val defaultCatalog: List<AmateurSatellite> = listOf(
        AmateurSatellite("iss-fm", 25544, "ISS (FM Voice)", "FM Voice", 437.800, 145.990, 67.0),
        AmateurSatellite("iss-aprs", 25544, "ISS (APRS 437.825)", "APRS 1200", 437.825, 437.825, null),
        AmateurSatellite("iss-sstv-u", 25544, "ISS (SSTV 437.550)", "SSTV UHF", 437.550, 0.0, null),
        AmateurSatellite("umka1-sstv", 57172, "UMKA-1 (RS40S · SSTV)", "SSTV", 437.625, 0.0, null),
        AmateurSatellite("sonate2-sstv", 59112, "SONATE-2 (SSTV)", "SSTV", 145.880, 0.0, null),
        AmateurSatellite("so50", 27607, "SO-50 (SaudiSat-1C)", "FM Voice", 436.795, 145.850, 67.0),
        AmateurSatellite("ao91", 43017, "AO-91 (RadFxSat)", "FM Voice", 145.960, 435.250, 67.0),
        AmateurSatellite("po101", 43678, "PO-101 (Diwata-2B)", "FM Voice", 145.900, 437.500, 141.3),
        AmateurSatellite("lilacsat2", 40908, "LilacSat-2 (CAS-3H)", "FM / APRS", 437.200, 144.350, null),
        AmateurSatellite("io86", 40931, "IO-86 (LAPAN-A2)", "FM Voice", 435.880, 145.880, 88.5),
        AmateurSatellite("rs38s-sstv", 57189, "RS38S (VIZARD-meteo)", "SSTV", 437.825, 0.0, null),
        AmateurSatellite("rs57s-sstv", 57182, "RS57S (Monitor-4)", "SSTV", 436.080, 0.0, null),
        AmateurSatellite("rs27s-sstv", 57203, "RS27S (UTMN2)", "SSTV", 436.125, 0.0, null),
        AmateurSatellite("rs18s-sstv", 67290, "RS18S (Cholbon)", "SSTV", 437.350, 0.0, null),
        AmateurSatellite("rs95s-sstv", 67291, "RS95S (QMR-KWT 2)", "SSTV", 436.950, 0.0, null),
        AmateurSatellite("hc1px-sstv", 67279, "HC1PX (Galapagos-UTE)", "SSTV", 437.050, 0.0, null)
    )

    private const val MU = 398600.4418 // km^3/s^2
    private const val RE = 6378.137 // WGS-84 equatorial radius km
    private const val J2 = 1.08262668e-3
    private const val DEG2RAD = PI / 180.0
    private const val RAD2DEG = 180.0 / PI

    private data class TleElements(
        val epochJd: Double,
        val incRad: Double,
        val raanRad: Double,
        val ecc: Double,
        val argpRad: Double,
        val meanAnomRad: Double,
        val meanMotionRadS: Double,
        val semiMajorKm: Double,
        val raanDotRadS: Double,
        val argpDotRadS: Double
    )

    private fun parseTle(line1: String, line2: String): TleElements? {
        if (line1.length < 68 || line2.length < 68) return null
        return try {
            val yr2 = line1.substring(18, 20).trim().toInt()
            val year = if (yr2 < 57) 2000 + yr2 else 1900 + yr2
            val dayOfYear = line1.substring(20, 32).trim().toDouble()
            val epochJd = jan1Julian(year) + (dayOfYear - 1.0)

            val inc = line2.substring(8, 16).trim().toDouble() * DEG2RAD
            val raan = line2.substring(17, 25).trim().toDouble() * DEG2RAD
            val ecc = ("0." + line2.substring(26, 33).trim()).toDouble()
            val argp = line2.substring(34, 42).trim().toDouble() * DEG2RAD
            val ma = line2.substring(43, 51).trim().toDouble() * DEG2RAD
            val revPerDay = line2.substring(52, 63).trim().toDouble()
            val nRadS = revPerDay * 2.0 * PI / 86400.0
            val a = (MU / (nRadS * nRadS)).pow(1.0 / 3.0)
            val p = a * (1.0 - ecc * ecc)
            val factor = -1.5 * nRadS * J2 * (RE / p).pow(2)
            val raanDot = factor * cos(inc)
            val argpDot = 0.75 * nRadS * J2 * (RE / p).pow(2) * (5.0 * cos(inc).pow(2) - 1.0)
            TleElements(epochJd, inc, raan, ecc, argp, ma, nRadS, a, raanDot, argpDot)
        } catch (_: Exception) {
            null
        }
    }

    private fun jan1Julian(year: Int): Double {
        val y = year - 1
        val a = y / 100
        val b = 2 - a + a / 4
        return kotlin.math.floor(365.25 * (y + 4716)) + kotlin.math.floor(30.6001 * 14) + 1.0 + b - 1524.5
    }

    private fun unixMsToJd(ms: Long): Double = ms / 86_400_000.0 + 2440587.5

    private fun gmstRad(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        var gmstDeg = 280.46061837 + 360.98564736629 * (jd - 2451545.0) + 0.000387933 * t * t - t * t * t / 38710000.0
        gmstDeg %= 360.0
        if (gmstDeg < 0) gmstDeg += 360.0
        return gmstDeg * DEG2RAD
    }

    private fun satEcefKm(el: TleElements, jd: Double): DoubleArray {
        val dtSec = (jd - el.epochJd) * 86400.0
        val m = (el.meanAnomRad + el.meanMotionRadS * dtSec) % (2.0 * PI)
        var eAnom = m
        repeat(6) {
            eAnom -= (eAnom - el.ecc * sin(eAnom) - m) / (1.0 - el.ecc * cos(eAnom))
        }
        val cosE = cos(eAnom)
        val sinE = sin(eAnom)
        val trueAnom = atan2(sqrt(1.0 - el.ecc * el.ecc) * sinE, cosE - el.ecc)
        val r = el.semiMajorKm * (1.0 - el.ecc * cosE)
        val u = el.argpRad + el.argpDotRadS * dtSec + trueAnom
        val raan = el.raanRad + el.raanDotRadS * dtSec

        val cosU = cos(u); val sinU = sin(u)
        val cosO = cos(raan); val sinO = sin(raan)
        val cosI = cos(el.incRad); val sinI = sin(el.incRad)

        val xEci = r * (cosO * cosU - sinO * sinU * cosI)
        val yEci = r * (sinO * cosU + cosO * sinU * cosI)
        val zEci = r * (sinU * sinI)

        val gmst = gmstRad(jd)
        val cosG = cos(gmst); val sinG = sin(gmst)
        val xEcef = cosG * xEci + sinG * yEci
        val yEcef = -sinG * xEci + cosG * yEci
        return doubleArrayOf(xEcef, yEcef, zEci)
    }

    private fun observerEcefKm(latDeg: Double, lonDeg: Double, altKm: Double): DoubleArray {
        val lat = latDeg * DEG2RAD
        val lon = lonDeg * DEG2RAD
        val f = 1.0 / 298.257223563
        val e2 = f * (2.0 - f)
        val sinLat = sin(lat); val cosLat = cos(lat)
        val n = RE / sqrt(1.0 - e2 * sinLat * sinLat)
        val x = (n + altKm) * cosLat * cos(lon)
        val y = (n + altKm) * cosLat * sin(lon)
        val z = (n * (1.0 - e2) + altKm) * sinLat
        return doubleArrayOf(x, y, z)
    }

    private fun computeLook(el: TleElements, ms: Long, obsLat: Double, obsLon: Double, altKm: Double = 0.05): SatelliteLookAngle {
        val jd = unixMsToJd(ms)
        val sat = satEcefKm(el, jd)
        val satNext = satEcefKm(el, unixMsToJd(ms + 1000L))
        val obs = observerEcefKm(obsLat, obsLon, altKm)

        val dx = sat[0] - obs[0]; val dy = sat[1] - obs[1]; val dz = sat[2] - obs[2]
        val range = sqrt(dx * dx + dy * dy + dz * dz)

        val dx2 = satNext[0] - obs[0]; val dy2 = satNext[1] - obs[1]; val dz2 = satNext[2] - obs[2]
        val range2 = sqrt(dx2 * dx2 + dy2 * dy2 + dz2 * dz2)
        val rangeRate = range2 - range // km/s

        val lat = obsLat * DEG2RAD; val lon = obsLon * DEG2RAD
        val sinLat = sin(lat); val cosLat = cos(lat)
        val sinLon = sin(lon); val cosLon = cos(lon)

        val east = -sinLon * dx + cosLon * dy
        val north = -sinLat * cosLon * dx - sinLat * sinLon * dy + cosLat * dz
        val up = cosLat * cosLon * dx + cosLat * sinLon * dy + sinLat * dz

        var az = atan2(east, north) * RAD2DEG
        if (az < 0) az += 360.0
        val elev = asin((up / range).coerceIn(-1.0, 1.0)) * RAD2DEG
        return SatelliteLookAngle(az, elev, range, rangeRate)
    }

    fun lookAngle(sat: AmateurSatellite, timeMs: Long, obsLat: Double, obsLon: Double): SatelliteLookAngle? {
        val el = parseTle(sat.tle1, sat.tle2) ?: return null
        return computeLook(el, timeMs, obsLat, obsLon)
    }

    fun predictPasses(
        satellites: List<AmateurSatellite>,
        obsLat: Double,
        obsLon: Double,
        hours: Int = 24,
        minElDeg: Double = 10.0
    ): List<SatellitePass> {
        val start = System.currentTimeMillis()
        val end = start + hours * 3_600_000L
        val passes = mutableListOf<SatellitePass>()
        val seenNorad = HashSet<Int>()

        for (sat in satellites) {
            if (!seenNorad.add(sat.noradId)) continue
            val el = parseTle(sat.tle1, sat.tle2) ?: continue
            var t = start
            while (t <= end) {
                val la = computeLook(el, t, obsLat, obsLon)
                if (la.elevationDeg >= 0.0) {
                    val pass = buildFullPass(sat, el, t, obsLat, obsLon)
                    if (pass != null) {
                        if (pass.maxElevationDeg >= minElDeg) passes.add(pass)
                        t = pass.losMs + 120_000L
                        continue
                    }
                }
                t += 30_000L
            }
        }
        return passes.sortedBy { it.aosMs }
    }

    private fun buildFullPass(
        sat: AmateurSatellite,
        el: TleElements,
        seedMs: Long,
        obsLat: Double,
        obsLon: Double
    ): SatellitePass? {
        var aos = seedMs
        var step = 10_000L
        while (step <= 1_800_000L) {
            val t = seedMs - step
            if (computeLook(el, t, obsLat, obsLon).elevationDeg >= 0.0) aos = t else break
            step += 10_000L
        }
        var los = seedMs
        step = 10_000L
        while (step <= 1_800_000L) {
            val t = seedMs + step
            if (computeLook(el, t, obsLat, obsLon).elevationDeg >= 0.0) los = t else break
            step += 10_000L
        }
        if (los <= aos) return null

        val pts = mutableListOf<SkyPoint>()
        var maxEl = -90.0
        var tca = aos
        var sampleT = aos
        while (sampleT <= los) {
            val la = computeLook(el, sampleT, obsLat, obsLon)
            pts.add(SkyPoint(la.azimuthDeg, la.elevationDeg.coerceAtLeast(0.0)))
            if (la.elevationDeg > maxEl) {
                maxEl = la.elevationDeg
                tca = sampleT
            }
            sampleT += 10_000L
        }
        if (pts.size < 2) return null
        return SatellitePass(
            satellite = sat,
            aosMs = aos,
            tcaMs = tca,
            losMs = los,
            maxElevationDeg = maxEl,
            aosAzimuthDeg = pts.first().azDeg,
            losAzimuthDeg = pts.last().azDeg,
            trackPoints = pts
        )
    }

    suspend fun fetchTles(noradIds: Set<Int>): Map<Int, Pair<String, String>> = withContext(Dispatchers.IO) {
        val out = mutableMapOf<Int, Pair<String, String>>()
        try {
            val conn = (URL("https://celestrak.org/NORAD/elements/gp.php?GROUP=amateur&FORMAT=tle").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "K10BlePlus-Android/1.0")
            }
            val lines = conn.inputStream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
            var i = 0
            while (i + 1 < lines.size) {
                if (lines[i].startsWith("1 ") && lines[i + 1].startsWith("2 ")) {
                    val norad = lines[i].substring(2, 7).trim().toIntOrNull()
                    if (norad != null && norad in noradIds) {
                        out[norad] = lines[i] to lines[i + 1]
                    }
                    i += 2
                } else {
                    i += 1
                }
            }
        } catch (_: Exception) {
        }
        out
    }
}
