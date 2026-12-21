package io.github.f0c.k10bleplus.sat

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Satellite pass quality grading ported from iOS PassQuality.swift.
 */
data class PassQuality(
    val aboveSec: Double = 0.0,
    val usableSec: Double = 0.0,
    val peakElDeg: Double = 0.0
) {
    enum class Grade(val rank: Int) {
        POOR(0), FAIR(1), GOOD(2), EXCELLENT(3)
    }

    val grade: Grade
        get() = when {
            peakElDeg >= 45.0 && usableSec >= 300.0 -> Grade.EXCELLENT
            peakElDeg >= 25.0 && usableSec >= 180.0 -> Grade.GOOD
            usableSec >= 60.0 -> Grade.FAIR
            else -> Grade.POOR
        }

    val usableMinutes: Int get() = (usableSec / 60.0).roundToInt()

    companion object {
        const val USABLE_EL_DEG = 10.0

        fun rate(pass: SatellitePass, obsLat: Double, obsLon: Double): PassQuality {
            val stepMs = 15_000L
            var above = 0.0
            var usable = 0.0
            var peak = pass.maxElevationDeg
            var t = pass.aosMs
            while (t <= pass.losMs) {
                val la = SatelliteEngine.lookAngle(pass.satellite, t, obsLat, obsLon)
                if (la != null && la.elevationDeg >= 0.0) {
                    above += stepMs / 1000.0
                    peak = max(peak, la.elevationDeg)
                    if (la.elevationDeg >= USABLE_EL_DEG) {
                        usable += stepMs / 1000.0
                    }
                }
                t += stepMs
            }
            return PassQuality(above, usable, peak)
        }
    }
}
