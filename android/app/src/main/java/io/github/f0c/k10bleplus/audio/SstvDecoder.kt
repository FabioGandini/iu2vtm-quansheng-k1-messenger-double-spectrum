package io.github.f0c.k10bleplus.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin SSTV decoder ported from iOS K10 BLE Plus (Sstv.swift).
 * Supports real-time progressive decoding and offline WAV decoding across 14 modes
 * (Robot 36/72, PD 50/90/120/160/180/240/290, Martin 1/2, Scottie 1/2/DX).
 */
data class SstvMode(
    val name: String,
    val vis: Int,
    val width: Int,
    val height: Int,
    val linesPerSync: Int,
    val periodMs: Double,
    val syncMs: Double,
    val chans: List<Chan>,
    val yuv: Boolean,
    val firstSyncMs: Double,
    val marks: List<Mark> = emptyList()
) {
    enum class Comp { Y, Y2, U, V, C, R, G, B }

    data class Chan(val comp: Comp, val startMs: Double, val durMs: Double)
    data class Mark(val fromMs: Double, val toMs: Double, val hz: FloatArray)

    val syncCount: Int get() = height / linesPerSync
    val seconds: Double get() = periodMs * syncCount / 1000.0
    val isSatellite: Boolean get() = name.startsWith("Robot") || name.startsWith("PD")

    companion object {
        private fun pd(name: String, vis: Int, w: Int, h: Int, pixMs: Double): SstvMode {
            val t = pixMs * w
            val p = 20.0 + 2.08
            return SstvMode(
                name = name, vis = vis, width = w, height = h, linesPerSync = 2,
                periodMs = p + 4.0 * t, syncMs = 20.0,
                chans = listOf(
                    Chan(Comp.Y, p, t),
                    Chan(Comp.V, p + t, t),
                    Chan(Comp.U, p + 2.0 * t, t),
                    Chan(Comp.Y2, p + 3.0 * t, t)
                ),
                yuv = true, firstSyncMs = 0.0,
                marks = listOf(Mark(20.4, 21.8, floatArrayOf(1500f)))
            )
        }

        private fun martin(name: String, vis: Int, s: Double): SstvMode {
            val g = 0.572
            val st = 4.862 + g
            return SstvMode(
                name = name, vis = vis, width = 320, height = 256, linesPerSync = 1,
                periodMs = 4.862 + 4.0 * g + 3.0 * s, syncMs = 4.862,
                chans = listOf(
                    Chan(Comp.G, st, s),
                    Chan(Comp.B, st + s + g, s),
                    Chan(Comp.R, st + 2.0 * (s + g), s)
                ),
                yuv = false, firstSyncMs = 0.0
            )
        }

        private fun scottie(name: String, vis: Int, s: Double): SstvMode {
            return SstvMode(
                name = name, vis = vis, width = 320, height = 256, linesPerSync = 1,
                periodMs = 9.0 + 3.0 * 1.5 + 3.0 * s, syncMs = 9.0,
                chans = listOf(
                    Chan(Comp.G, -(2.0 * s + 1.5), s),
                    Chan(Comp.B, -s, s),
                    Chan(Comp.R, 10.5, s)
                ),
                yuv = false, firstSyncMs = 9.0 + 1.5 + s + 1.5 + s,
                marks = listOf(Mark(9.3, 10.3, floatArrayOf(1500f)))
            )
        }

        val all: List<SstvMode> = listOf(
            SstvMode(
                name = "Robot 36", vis = 8, width = 320, height = 240, linesPerSync = 1,
                periodMs = 150.0, syncMs = 9.0,
                chans = listOf(Chan(Comp.Y, 12.0, 88.0), Chan(Comp.C, 106.0, 44.0)),
                yuv = true, firstSyncMs = 0.0,
                marks = listOf(
                    Mark(9.5, 11.5, floatArrayOf(1500f)),
                    Mark(100.5, 104.0, floatArrayOf(1500f, 2300f))
                )
            ),
            SstvMode(
                name = "Robot 72", vis = 12, width = 320, height = 240, linesPerSync = 1,
                periodMs = 300.0, syncMs = 9.0,
                chans = listOf(
                    Chan(Comp.Y, 12.0, 138.0),
                    Chan(Comp.V, 156.0, 69.0),
                    Chan(Comp.U, 231.0, 69.0)
                ),
                yuv = true, firstSyncMs = 0.0,
                marks = listOf(
                    Mark(9.5, 11.5, floatArrayOf(1500f)),
                    Mark(150.5, 154.0, floatArrayOf(1500f)),
                    Mark(225.5, 229.0, floatArrayOf(2300f))
                )
            ),
            pd("PD 50", 93, 320, 256, 0.286),
            pd("PD 90", 99, 320, 256, 0.532),
            pd("PD 120", 95, 640, 496, 0.19),
            pd("PD 160", 98, 512, 400, 0.382),
            pd("PD 180", 96, 640, 496, 0.286),
            pd("PD 240", 97, 640, 496, 0.382),
            pd("PD 290", 94, 800, 616, 0.286),
            martin("Martin 1", 44, 146.432),
            martin("Martin 2", 40, 73.216),
            scottie("Scottie 1", 60, 138.24),
            scottie("Scottie 2", 56, 88.064),
            scottie("Scottie DX", 76, 345.6)
        )

        val satellite: List<SstvMode> = all.filter { it.isSatellite }
        fun byVis(v: Int): SstvMode? = all.firstOrNull { it.vis == v }
    }
}

class SstvImage(
    val mode: SstvMode,
    val rgba: ByteArray,
    var lines: Int = 0,
    var received: Int = 0,
    val rows: BooleanArray = BooleanArray(mode.height),
    val fromVis: Boolean = true,
    val topKnown: Boolean = true,
    var startSample: Int = 0,
    var done: Boolean = false,
    var endSample: Int = 0,
    var endAligned: Boolean = false,
    var heardStartSample: Int = 0,
    var heardEndSample: Int = 0
)

class SstvDecoder(
    val sampleRate: Double = 8000.8,
    modes: List<SstvMode> = SstvMode.all
) {
    val modes: List<SstvMode> = modes.ifEmpty { SstvMode.all }

    var onUpdate: ((SstvImage) -> Unit)? = null
    var onFinish: ((SstvImage) -> Unit)? = null
    var current: SstvImage? = null
        private set
    var enhance: Boolean = true

    private val dph = 2.0 * PI * 1900.0 / sampleRate
    private val taps: FloatArray
    private val ringI: FloatArray
    private val ringQ: FloatArray
    private var rp = 0
    private var pI = 1f
    private var pQ = 0f

    // Dynamic primitive buffers for frequency / signal-present / weight
    private var fBuf = FloatArray(16384)
    private var okBuf = BooleanArray(16384)
    private var wtBuf = FloatArray(16384)
    private var fLen = 0
    private var base = 0
    private val produced: Int get() = base + fLen

    private var env = 0f
    private var envSlow = 0f
    private var envMid = 0f
    private var peak = 0f
    private val envA = (1.0 - exp(-1.0 / (sampleRate * 0.002))).toFloat()
    private val slowA = (1.0 - exp(-1.0 / (sampleRate * 0.02))).toFloat()
    private val midA = (1.0 - exp(-1.0 / (sampleRate * 0.15))).toFloat()
    private val peakDecay = exp(-1.0 / (sampleRate * 30.0)).toFloat()

    private val half = max(1, (sampleRate * 0.001).toInt())
    private var smSum = 0.0
    private var smAt = 0
    private var leaderRun = 0
    private var leaderLen = 0
    private var leaderEnd = 0
    private var inSync = false
    private var syncStart = 0
    private val visCand = ArrayDeque<Int>()

    private data class Pulse(val start: Int, val end: Int, val hz: Float)
    private val pulses = ArrayList<Pulse>()
    private var lookFrom = 0
    private var lastR = 1.0
    private var hdrT: Double? = null
    private var hdrR: Double = 1.0

    private data class Anchor(var k: Int, val t: Double)
    private data class Run(var k: Int, val idx: List<Int>)

    private var mode: SstvMode? = null
    private var r = 1.0
    private var b = 0.0
    private var bNom = 0.0
    private val anchors = ArrayList<Anchor>()
    private val segs = ArrayList<Int>()
    private var runs = mutableListOf<Run>()
    private val queue = ArrayDeque<Pulse>()
    private var slipCand: Double? = null
    private var nextK = 0
    private val planes = HashMap<SstvMode.Comp, Array<ShortArray?>>()
    private var rowOK = BooleanArray(0)
    private var valid = BooleanArray(0)
    private var rowNoise = FloatArray(0)
    private var chromaIsV = arrayOfNulls<Boolean>(0)
    private var fromVis = true
    private var topKnown = true
    private var imgStart = 0
    private var kCap = 0

    private var cI = 1.0
    private var cQ = 0.0
    private val rotC = cos(dph)
    private val rotS = sin(dph)
    private var renorm = 0

    init {
        var n = (sampleRate * 0.003).toInt() or 1
        n = max(n, 11)
        val fc = 1000.0 / sampleRate
        val m = (n - 1) / 2.0
        val h = DoubleArray(n) { i ->
            val x = i - m
            val s = if (x == 0.0) 2.0 * fc else sin(2.0 * PI * fc * x) / (PI * x)
            val w = 0.42 - 0.5 * cos(2.0 * PI * i / (n - 1)) + 0.08 * cos(4.0 * PI * i / (n - 1))
            s * w
        }
        val sum = h.sum()
        taps = FloatArray(n) { (h[it] / sum).toFloat() }
        ringI = FloatArray(n)
        ringQ = FloatArray(n)
        segs.add(0)
    }

    private fun ms(v: Double): Double = v * sampleRate / 1000.0 / r
    private fun ms(v: Double, rr: Double): Double = v * sampleRate / 1000.0 / rr

    private fun ensureCapacity(extra: Int) {
        val needed = fLen + extra
        if (needed <= fBuf.size) return
        var newCap = fBuf.size
        while (newCap < needed) newCap *= 2
        fBuf = fBuf.copyOf(newCap)
        okBuf = okBuf.copyOf(newCap)
        wtBuf = wtBuf.copyOf(newCap)
    }

    fun feed(x: ShortArray) {
        if (x.isEmpty()) return
        ensureCapacity(x.size)
        val n = taps.size
        for (v in x) {
            val s = v.toFloat()
            ringI[rp] = s * cI.toFloat()
            ringQ[rp] = -s * cQ.toFloat()
            val nI = cI * rotC - cQ * rotS
            val nQ = cI * rotS + cQ * rotC
            cI = nI; cQ = nQ
            renorm += 1
            if (renorm == 4096) {
                renorm = 0
                val mag = sqrt(cI * cI + cQ * cQ)
                cI /= mag; cQ /= mag
            }
            var i = 0f
            var q = 0f
            var k = rp
            for (t in 0 until n) {
                i += taps[t] * ringI[k]
                q += taps[t] * ringQ[k]
                k = if (k == 0) n - 1 else k - 1
            }
            rp = if (rp + 1 == n) 0 else rp + 1
            val d = atan2((q * pI - i * pQ).toDouble(), (i * pI + q * pQ).toDouble())
            pI = i; pQ = q
            val hz = 1900f + (d * sampleRate / (2.0 * PI)).toFloat()
            fBuf[fLen] = min(2900f, max(900f, hz))
            val mag2 = i * i + q * q
            val mag = sqrt(mag2)
            env += (mag - env) * envA
            envSlow += (mag - envSlow) * slowA
            envMid += (mag - envMid) * midA
            peak = max(envSlow, peak * peakDecay)
            okBuf[fLen] = env > max(FLOOR_ABS, peak * FLOOR_REL) && (!enhance || mag > envMid * 0.15f)
            wtBuf[fLen] = mag2
            fLen++
        }
        detect()
        processQueue(false)
        render(produced)
        trim()
    }

    fun finish() {
        processQueue(true)
        render(produced + (sampleRate * 0.006).toInt())
        if (mode != null) finalizeImage()
    }

    private fun at(t: Double): Float {
        val i = floor(t).toInt() - base
        if (i < 0) return if (fLen > 0) fBuf[0] else 1900f
        if (i + 1 >= fLen) return if (fLen > 0) fBuf[fLen - 1] else 1900f
        val w = (t - (i + base)).toFloat()
        return fBuf[i] * (1f - w) + fBuf[i + 1] * w
    }

    private fun mean(t0: Double, t1: Double): Float {
        val i0 = max(t0.roundToInt(), base)
        val i1 = min(t1.roundToInt(), produced)
        if (i1 <= i0) return at(t0)
        var s = 0f
        for (i in i0 until i1) s += fBuf[i - base]
        return s / (i1 - i0).toFloat()
    }

    private fun present(t0: Double, t1: Double): Double {
        val a = t0.roundToInt()
        val z = t1.roundToInt()
        if (z <= a) {
            val i = a - base
            return if (i in 0 until fLen && okBuf[i]) 1.0 else 0.0
        }
        var n = 0
        val lo = max(a, base)
        val hi = max(lo, min(z, produced))
        for (i in lo until hi) if (okBuf[i - base]) n++
        return n.toDouble() / (z - a).toDouble()
    }

    private fun inband(t0: Double, t1: Double, rr: Double): Double {
        val i0 = max(t0.roundToInt(), base)
        val i1 = min(t1.roundToInt(), produced)
        val lo = (1400.0 * rr).toFloat()
        val hi = (2400.0 * rr).toFloat()
        var n = 0
        var k = 0
        for (i in i0 until max(i0, i1)) {
            if (okBuf[i - base]) {
                n++
                val v = fBuf[i - base]
                if (v in lo..hi) k++
            }
        }
        return if (n > 0) k.toDouble() / n.toDouble() else 0.0
    }

    private fun pixel(t0: Double, t1: Double, tc: Double): Short {
        val i0 = max(t0.roundToInt(), base)
        val i1 = min(t1.roundToInt(), produced)
        if (i1 - i0 < 2) {
            val i = tc.roundToInt() - base
            if (i !in 0 until fLen || !okBuf[i]) return -1
            return level(at(tc)).toShort()
        }
        var s = 0f
        var sw = 0f
        var n = 0
        for (i in i0 until i1) {
            if (okBuf[i - base]) {
                val w = if (enhance) wtBuf[i - base] else 1f
                s += fBuf[i - base] * w
                sw += w
                n++
            }
        }
        if (n * 2 < i1 - i0 || sw <= 0f) return -1
        return level(s / sw).toShort()
    }

    private fun level(hz: Float): Int {
        val v = (hz.toDouble() / r - 1500.0) / 800.0 * 255.0
        return max(0, min(255, v.roundToInt()))
    }

    // MARK: Detection (VIS, MMSSTV Preamble, Sync Pulses)

    private fun detect() {
        while (smAt + half < produced) {
            if (smAt == 0) {
                var sum = 0.0
                for (j in 0 until half) sum += fBuf[j - base].toDouble()
                smSum = sum
            }
            if ((smAt and 0xFFFF) == 0 && smAt > half) {
                smSum = 0.0
                for (j in (smAt - half - 1) until (smAt + half)) smSum += fBuf[j - base].toDouble()
            }
            smSum += fBuf[smAt + half - base].toDouble()
            if (smAt - half - 1 >= 0) smSum -= fBuf[smAt - half - 1 - base].toDouble()
            val v = (smSum / (min(smAt, half) + half + 1).toDouble()).toFloat()
            val t = smAt
            val here = okBuf[t - base]
            smAt++

            while (visCand.isNotEmpty() && visCand.first() + (sampleRate * 0.31).toInt() < t) {
                val c = visCand.removeFirst()
                val res = tryVis(c)
                if (res != null) {
                    val (m, rr, end) = res
                    startImage(m, rr, end.toDouble() + m.firstSyncMs * sampleRate / 1000.0 / rr, vis = true, top = true)
                }
            }

            if (here && v > 1780f && v < 2020f) {
                leaderRun++
                leaderEnd = t
                if (leaderRun == (sampleRate * 0.01).toInt()) checkPreamble(t - leaderRun + 1)
            } else {
                if (leaderRun > 0) leaderLen = if (here) leaderRun else 0
                leaderRun = 0
                if (!here) leaderLen = 0
                if (here && v < 1550f && leaderLen > (sampleRate * 0.08).toInt() && t - leaderEnd < (sampleRate * 0.003).toInt()) {
                    visCand.addLast(t)
                    leaderLen = 0
                }
            }

            if (here && v < 1350f) {
                if (!inSync) {
                    inSync = true
                    syncStart = t
                }
            } else if (inSync) {
                inSync = false
                if (here) gotPulse(syncStart, t)
            }
        }
    }

    private fun tryVis(c: Int): Triple<SstvMode, Double, Int>? {
        val s = sampleRate / 1000.0
        val t = c.toDouble()
        if (present(t - 100.0 * s, t + 300.0 * s) <= 0.9) return null
        val lead = mean(t - 100.0 * s, t - 10.0 * s)
        if (abs(lead - 1900f) >= 80f) return null
        val rr = lead.toDouble() / 1900.0
        fun win(a: Double, b: Double): Double = mean(t + a * s / rr, t + b * s / rr).toDouble() / rr
        if (abs(win(5.0, 25.0) - 1200.0) >= 70.0 || abs(win(275.0, 295.0) - 1200.0) >= 80.0) return null
        var code = 0
        var ones = 0
        for (i in 0 until 8) {
            val x = win(30.0 * (i + 1) + 5.0, 30.0 * (i + 1) + 25.0)
            if (x <= 1020.0 || x >= 1380.0) return null
            if (x < 1200.0) {
                ones++
                if (i < 7) code = code or (1 shl i)
            }
        }
        if (ones % 2 != 0) return null
        val m = modes.firstOrNull { it.vis == code } ?: return null
        return Triple(m, rr, c + (300.0 * s / rr).roundToInt())
    }

    private fun checkPreamble(ls: Int) {
        val tones = floatArrayOf(1900f, 1500f, 1900f, 1500f, 2300f, 1500f, 2300f, 1500f)
        val s = sampleRate / 1000.0
        var ratio = 0.0
        for (i in tones.indices) {
            val a = ls - 800.0 * s + (i * 100.0 + 15.0) * s
            val z = a + 70.0 * s
            if (a < base.toDouble() || present(a, z) <= 0.9) return
            val m = mean(a, z)
            if (abs(m - tones[i]) >= 90f) return
            ratio += (m / tones[i]).toDouble()
        }
        val rr = min(1.03, max(0.97, ratio / 8.0))
        if (mode != null) finalizeImage()
        hdrT = ls + 910.0 * s / rr
        hdrR = rr
        lastR = rr
    }

    private fun fits(p: Pulse, m: SstvMode, rr: Double): Boolean {
        val len = (p.end - p.start) / ms(1.0, rr)
        return len > m.syncMs * 0.65 && len < m.syncMs * 1.5 && abs(p.hz.toDouble() / rr - 1200.0) < 80.0
    }

    private fun strong(p: Pulse, m: SstvMode, rr: Double): Boolean {
        val len = (p.end - p.start) / ms(1.0, rr)
        return len > m.syncMs * 0.8 && len < m.syncMs * 1.25 && abs(p.hz.toDouble() / rr - 1200.0) < 50.0
    }

    private data class TemplateRes(val bad: Int, val n: Int, val err: Double)

    private fun template(m: SstvMode, ts: Double, rr: Double): TemplateRes {
        var bad = 0
        var n = 0
        var err = 0.0
        for (mk in m.marks) {
            val a = ts + ms(mk.fromMs, rr)
            val z = ts + ms(mk.toMs, rr)
            if (z.toInt() >= produced || a.toInt() < base || present(a, z) < 0.8) continue
            val hz = mean(a, z) / rr.toFloat()
            var d = Double.MAX_VALUE
            for (h in mk.hz) d = min(d, abs(hz - h).toDouble())
            n++
            err += d
            if (d > 150.0) bad++
        }
        return TemplateRes(bad, n, if (n > 0) err / n else 0.0)
    }

    private fun gotPulse(start: Int, end: Int) {
        if (start - (sampleRate * 0.002).toInt() < base) return
        if (present(start - sampleRate * 0.002, (end + half).toDouble()) < 1.0) return
        var s = 0f
        for (i in start until end) s += fBuf[i - base]
        val p = Pulse(start, end, s / (end - start).toFloat())
        if (abs(p.hz - 1200f) >= 120f) return
        pulses.add(p)
        if (pulses.size > 3000) pulses.subList(0, pulses.size - 3000).clear()
        val m = mode
        if (m != null) {
            if (fits(p, m, r)) queue.addLast(p)
        } else {
            identify(p)
        }
    }

    private fun identify(p: Pulse) {
        if (p.start < lookFrom) return
        val ht = hdrT
        if (ht != null && produced - ht > 300.0 * sampleRate) hdrT = null

        val activeHt = hdrT
        if (activeHt != null) {
            var bestM: SstvMode? = null
            var bestN = 0
            var bestErr = Double.MAX_VALUE
            for (m in modes) {
                val t0 = activeHt + ms(m.firstSyncMs, hdrR)
                val period = ms(m.periodMs, hdrR)
                var n = 0
                var err = 0.0
                var tn = 0
                for (q in pulses) {
                    if (q.end <= t0 || !fits(q, m, hdrR)) continue
                    val ts = q.end - ms(m.syncMs, hdrR)
                    val x = (ts - t0) / period
                    val k = Math.rint(x)
                    if (k < 0.0 || k >= m.syncCount || abs(x - k) * period > ms(3.0, hdrR) + 0.004 * (ts - t0)) continue
                    val tp = template(m, ts, hdrR)
                    if (tp.bad > 0) continue
                    n++
                    err += tp.err
                    tn += tp.n
                }
                if (n < 2) continue
                val e = if (tn > 0) err / n else 0.0
                if (bestM == null || n > bestN || (n == bestN && e < bestErr)) {
                    bestM = m; bestN = n; bestErr = e
                }
            }
            if (bestM != null) {
                startImage(bestM, hdrR, activeHt + ms(bestM.firstSyncMs, hdrR), vis = false, top = true)
                return
            }
        }

        val rr = if (hdrT != null) hdrR else lastR
        var bestM: SstvMode? = null
        var bestErr = Double.MAX_VALUE
        var bestChain: List<Pulse>? = null

        for (m in modes) {
            if (!fits(p, m, rr)) continue
            val period = ms(m.periodMs, rr)
            val tol = ms(3.0, rr)
            fun prev(x: Pulse): Pulse? {
                for (idx in pulses.size - 1 downTo 0) {
                    val q = pulses[idx]
                    if (q.end >= x.end - (2.0 * ms(m.syncMs, rr)).toInt()) continue
                    val d = (x.end - q.end).toDouble()
                    if (d > 4.2 * period) break
                    if (q.start < lookFrom || !fits(q, m, rr)) continue
                    val n = Math.rint(d / period)
                    if (n >= 1.0 && abs(d - n * period) <= tol) return q
                }
                return null
            }
            val q1 = prev(p) ?: continue
            val q2 = prev(q1) ?: continue
            val chain = mutableListOf(q2, q1, p)
            if (m.marks.isEmpty()) {
                val q3 = prev(q2) ?: continue
                chain.add(0, q3)
            }
            if (inband(chain[0].start.toDouble(), p.end.toDouble(), rr) < 0.75) continue
            var on = 0
            var off = 0
            for (q in pulses) {
                if (q.end >= chain[0].start && q.end <= p.end && q.start >= lookFrom && fits(q, m, rr)) {
                    val d = (p.end - q.end).toDouble()
                    val n = Math.rint(d / period)
                    if (abs(d - n * period) <= tol + 0.002 * d) on++ else off++
                }
            }
            if (off > max(1, on / 2)) continue
            var err = 0.0
            var tn = 0
            var bad = 0
            for (q in chain) {
                val tp = template(m, q.end - ms(m.syncMs, rr), rr)
                bad += tp.bad
                err += tp.err * tp.n
                tn += tp.n
            }
            if (bad > 0) continue
            val e = if (tn > 0) err / tn else 0.0
            if (bestM == null || e < bestErr) {
                bestM = m; bestErr = e; bestChain = chain
            }
        }
        val foundM = bestM ?: return
        val foundChain = bestChain ?: return
        val ht2 = hdrT
        if (ht2 != null && p.end - ht2 < foundM.syncCount * ms(foundM.periodMs, hdrR)) {
            startImage(foundM, hdrR, ht2 + ms(foundM.firstSyncMs, hdrR), vis = false, top = true)
            return
        }
        startImage(foundM, rr, lookBack(foundChain, foundM, rr).end - ms(foundM.syncMs, rr), vis = false, top = false)
    }

    private fun lookBack(chain: List<Pulse>, m: SstvMode, rr: Double): Pulse {
        val p0 = ms(m.periodMs, rr)
        val n0 = Math.rint((chain.last().end - chain.first().end) / p0)
        val period = if (n0 >= 2.0) min(p0 * 1.02, max(p0 * 0.98, (chain.last().end - chain.first().end) / n0)) else p0
        val maxN = max(2.0, floor(4.0 * sampleRate / period))
        var first = chain.first()
        while (true) {
            var hit: Pulse? = null
            for (idx in pulses.size - 1 downTo 0) {
                val q = pulses[idx]
                if (q.end >= first.end - (2.0 * ms(m.syncMs, rr)).toInt()) continue
                val d = (first.end - q.end).toDouble()
                if (d > (maxN + 0.5) * period) break
                if (q.start < lookFrom || !fits(q, m, rr)) continue
                val n = Math.rint(d / period)
                if (n < 1.0 || abs(d - n * period) > ms(3.0, rr) + 0.002 * d) continue
                val ts = q.end - ms(m.syncMs, rr)
                if (template(m, ts, rr).bad != 0 || inband(q.end.toDouble(), ts + period, rr) < 0.65) continue
                hit = q
                break
            }
            if (hit == null) return first
            first = hit
        }
    }

    // MARK: Line Phase

    private fun startImage(m: SstvMode, rr: Double, t0: Double, vis: Boolean, top: Boolean) {
        if (mode != null) finalizeImage()
        mode = m; r = rr; lastR = rr; fromVis = vis; topKnown = top
        bNom = ms(m.periodMs); b = bNom
        anchors.clear(); anchors.add(Anchor(0, t0))
        segs.clear(); segs.add(0)
        refit()
        slipCand = null
        hdrT = null
        queue.clear()
        for (p in pulses) {
            if (p.end - ms(m.syncMs) > t0 + ms(m.syncMs) && fits(p, m, rr)) queue.addLast(p)
        }
        nextK = 0
        kCap = if (top) m.syncCount else m.syncCount + m.syncCount / 2
        clearLines(m)
        imgStart = t0.toInt()
        val rgba = ByteArray(m.width * m.height * 4)
        var i = 3
        while (i < rgba.size) {
            rgba[i] = 0xFF.toByte()
            i += 4
        }
        current = SstvImage(
            mode = m, rgba = rgba, lines = 0, received = 0,
            rows = BooleanArray(m.height), fromVis = vis, topKnown = top,
            startSample = imgStart, done = false
        )
        processQueue(false)
    }

    private fun clearLines(m: SstvMode) {
        planes.clear()
        for (c in m.chans) planes[c.comp] = arrayOfNulls(kCap)
        rowOK = BooleanArray(kCap)
        valid = BooleanArray(m.width * m.height)
        rowNoise = FloatArray(kCap)
        chromaIsV = arrayOfNulls(kCap)
    }

    private fun processQueue(all: Boolean) {
        val m = mode ?: run { queue.clear(); return }
        val maxMarkTo = m.marks.maxOfOrNull { it.toMs } ?: m.syncMs
        val wait = ms(maxMarkTo + 2.0) - ms(m.syncMs)
        while (queue.isNotEmpty() && (all || queue.first().end + wait < produced)) {
            anchor(queue.removeFirst(), m)
        }
    }

    private fun anchor(p: Pulse, m: SstvMode) {
        val ts = p.end - ms(m.syncMs)
        val last = anchors.lastOrNull() ?: return
        val dt = ts - last.t
        if (dt <= 2.0 * ms(m.syncMs)) return
        val n = max(1, ceil(dt / b - 0.15).toInt())
        val k = last.k + n
        if (k >= kCap) return
        val res = dt - n * b
        if (abs(res) <= ms(3.0) + 0.004 * dt) {
            slipCand = null
            anchors.add(Anchor(k, ts))
            refit()
            return
        }
        if (!strong(p, m, r)) return
        val tp = template(m, ts, r)
        if (m.marks.isNotEmpty() && tp.n > 0 && tp.bad > 0) return
        val c = slipCand
        if (c != null) {
            val d = ts - c
            val nn = Math.rint(d / b)
            val dc = c - last.t
            val nc = max(1, ceil(dc / b - 0.15).toInt())
            if (nn in 1.0..3.0 && abs(d - nn * b) <= ms(3.0) && dc > 2.0 * ms(m.syncMs) && last.k + nc + nn.toInt() < kCap) {
                segs.add(anchors.size)
                anchors.add(Anchor(last.k + nc, c))
                anchors.add(Anchor(last.k + nc + nn.toInt(), ts))
                refit()
                slipCand = null
                return
            }
        }
        slipCand = ts
    }

    private fun lineStart(k: Int): Double = lineAt(k).first

    private fun lineAt(k: Int): Pair<Double, Double> {
        var j = 0
        for (i in runs.size - 1 downTo 0) {
            if (runs[i].k <= k) {
                j = i
                break
            }
        }
        val idx = runs[j].idx
        if (idx.size < 2) return Pair(anchors[idx[0]].t + b * (k - anchors[idx[0]].k), b)
        val w = 12
        var pts = idx.filter { abs(anchors[it].k - k) <= w }
        if (pts.size < 4) pts = idx.sortedBy { abs(anchors[it].k - k) }.take(4)
        val n = pts.size.toDouble()
        val mk = pts.sumOf { anchors[it].k.toDouble() } / n
        val mt = pts.sumOf { anchors[it].t } / n
        var sxy = 0.0
        var sxx = 0.0
        var kMin = Int.MAX_VALUE
        var kMax = Int.MIN_VALUE
        for (i in pts) {
            val ak = anchors[i].k
            if (ak < kMin) kMin = ak
            if (ak > kMax) kMax = ak
            val dk = ak - mk
            sxy += dk * (anchors[i].t - mt)
            sxx += dk * dk
        }
        val bb = if (kMax - kMin >= 6 && sxx > 0.0) min(bNom * 1.02, max(bNom * 0.98, sxy / sxx)) else b
        return Pair(mt + bb * (k - mk), bb)
    }

    private fun refit() {
        val aList = anchors
        val iv = ArrayList<Double>()
        for (i in 1 until aList.size) {
            val dk = aList[i].k - aList[i - 1].k
            if (dk in 1..2) iv.add((aList[i].t - aList[i - 1].t) / dk.toDouble())
        }
        var bb = b
        if (iv.size >= 5) {
            iv.sort()
            bb = min(bNom * 1.02, max(bNom * 0.98, iv[iv.size / 2]))
        }
        fun dev(i: Int, j: Int): Double = abs((aList[j].t - aList[i].t) - (aList[j].k - aList[i].k) * bb)
        fun near(i: Int, j: Int): Boolean = dev(i, j) <= ms(1.2) + 0.0005 * abs(aList[j].t - aList[i].t)
        val forced = segs.toSet()
        val groups = ArrayList<List<Int>>()
        var cur = ArrayList<Int>()
        for (i in aList.indices) {
            if (cur.isEmpty() || forced.contains(i)) {
                if (cur.isNotEmpty()) groups.add(cur)
                cur = arrayListOf(i)
                continue
            }
            val p = cur.last()
            if (near(p, i)) {
                cur.add(i)
                continue
            }
            if (i + 1 < aList.size && !forced.contains(i + 1)) {
                if (near(p, i + 1)) continue
                if (!near(i, i + 1)) continue
            }
            groups.add(cur)
            cur = arrayListOf(i)
        }
        if (cur.isNotEmpty()) groups.add(cur)
        var sxy = 0.0
        var sxx = 0.0
        var span = 0
        for (g in groups) {
            if (g.size < 2) continue
            val n = g.size.toDouble()
            val mk = g.sumOf { aList[it].k.toDouble() } / n
            val mt = g.sumOf { aList[it].t } / n
            for (j in g) {
                val dk = aList[j].k - mk
                sxy += dk * (aList[j].t - mt)
                sxx += dk * dk
            }
            span += aList[g.last()].k - aList[g.first()].k
        }
        if (span >= 8 && sxx > 0.0) bb = min(bNom * 1.02, max(bNom * 0.98, sxy / sxx))
        b = bb
        runs = groups.map { Run(aList[it.first()].k, it) }.toMutableList()
    }

    // MARK: Rendering

    private fun render(upTo: Int) {
        val m = mode ?: return
        val cur = current ?: return
        val lastEnd = m.chans.maxOf { it.startMs + it.durMs } + 3.0
        var changed = false
        fun over(): Boolean = nextK >= m.syncCount && (topKnown || nextK >= kCap || signalEnded(m))
        while (!over() && lineStart(nextK) + ms(lastEnd) < upTo) {
            sampleLine(m, nextK)
            if (nextK < m.syncCount) composeLine(m, nextK)
            nextK++
            changed = true
        }
        if (changed) {
            val n = min(nextK, m.syncCount)
            cur.lines = n * m.linesPerSync
            var okCnt = 0
            for (i in 0 until n) if (rowOK[i]) okCnt++
            cur.received = okCnt * m.linesPerSync
            onUpdate?.invoke(cur)
        }
        if (over()) finalizeImage()
    }

    private fun quietLines(m: SstvMode): Int = max(4, ceil(3000.0 / m.periodMs).toInt())
    private fun good(k: Int): Boolean = rowOK[k] && rowNoise[k] < 0.2f
    private fun signalEnded(m: SstvMode): Boolean {
        val q = quietLines(m)
        if (nextK < q) return false
        for (i in (nextK - q) until nextK) if (good(i)) return false
        return true
    }

    private fun alignShift(m: SstvMode): Int {
        val n = min(nextK, kCap)
        fun solid(k: Int): Boolean {
            if (k !in 0 until n || !good(k)) return false
            var cnt = 0
            for (j in max(0, k - 4)..k) if (good(j)) cnt++
            return cnt >= 3
        }
        var last = -1
        for (a in anchors) if (solid(a.k) && a.k > last) last = a.k
        if (last < 0) return 0
        if (last >= m.syncCount) return last - (m.syncCount - 1)
        if (n - 1 - last < quietLines(m)) return 0
        val lo = max(0, last - 7)
        var gCnt = 0
        var nSum = 0f
        val span = last - lo + 1
        for (j in lo..last) {
            if (good(j)) gCnt++
            nSum += rowNoise[j]
        }
        if (gCnt < 6 || nSum / span > 0.1f) return 0
        return last - (m.syncCount - 1)
    }

    private fun sampleLine(m: SstvMode, k: Int) {
        val (t0, bk) = lineAt(k)
        val spm = bk / m.periodMs
        for ((ci, c) in m.chans.withIndex()) {
            val st = t0 + c.startMs * spm
            val pw = c.durMs * spm / m.width
            val g = min(0.5 * spm, c.durMs * spm * 0.02)
            val lo = st + g
            val hi = st + c.durMs * spm - g
            val row = ShortArray(m.width) { -1 }
            var got = 0
            val inb = if (ci == 0) inband(st, st + c.durMs * spm, r) else 1.0
            val clean = inb >= 0.65
            if (ci == 0) rowNoise[k] = (1.0 - inb).toFloat()
            for (x in 0 until m.width) {
                val tc = min(hi, max(lo, st + (x + 0.5) * pw))
                val v = if (pw > 1.5) pixel(tc - pw / 2.0, tc + pw / 2.0, tc) else pixel(tc, tc, tc)
                row[x] = v
                if (v >= 0) got++
            }
            planes[c.comp]?.set(k, row)
            if (ci == 0) rowOK[k] = got * 2 >= m.width && clean
        }
        if (m.chans.any { it.comp == SstvMode.Comp.C }) {
            val a = t0 + 100.5 * spm
            val z = t0 + 104.0 * spm
            chromaIsV[k] = if (present(a, z) >= 0.8) (mean(a, z).toDouble() / r < 1900.0) else null
        }
    }

    private fun composeLine(m: SstvMode, k: Int) {
        val cur = current ?: return
        val w = m.width

        fun put(line: Int, src: Int, rgbAt: (Int) -> Int) {
            if (line >= m.height) return
            for (x in 0 until w) {
                val packed = rgbAt(x)
                val o = (line * w + x) * 4
                if (packed == -1) {
                    cur.rgba[o] = MISSING_GRAY
                    cur.rgba[o + 1] = MISSING_GRAY
                    cur.rgba[o + 2] = MISSING_GRAY
                    valid[line * w + x] = false
                } else {
                    cur.rgba[o] = ((packed ushr 16) and 0xFF).toByte()
                    cur.rgba[o + 1] = ((packed ushr 8) and 0xFF).toByte()
                    cur.rgba[o + 2] = (packed and 0xFF).toByte()
                    valid[line * w + x] = (packed and 0x0100_0000) != 0
                }
            }
            cur.rows[line] = rowOK[src]
        }

        fun row(c: SstvMode.Comp, kk: Int): ShortArray? {
            if (kk !in 0 until m.syncCount) return null
            val raw = planes[c]?.get(kk) ?: return null
            if (!enhance) return raw
            val q = rowNoise[kk]
            val noisy = q > 0.06f
            if (c == SstvMode.Comp.U || c == SstvMode.Comp.V || c == SstvMode.Comp.C) {
                if (!noisy) return smooth(raw, 1)
                val g = max(0f, min(1f, 1f - (q - 0.06f) / 0.14f))
                val sm = smooth(raw, 3)
                for (i in sm.indices) {
                    if (sm[i] >= 0) sm[i] = (128f + (sm[i] - 128f) * g).roundToInt().toShort()
                }
                return sm
            }
            return if (noisy) median3(raw) else raw
        }

        fun ch(v: Short): Int = if (v < 0) 128 else v.toInt()
        fun packRgb(r: Int, g: Int, b: Int, ok: Boolean): Int =
            (if (ok) 0x0100_0000 else 0) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

        if (!m.yuv) {
            val rr = row(SstvMode.Comp.R, k) ?: return
            val gg = row(SstvMode.Comp.G, k) ?: return
            val bb = row(SstvMode.Comp.B, k) ?: return
            put(k, k) { x ->
                if (gg[x] < 0) -1
                else {
                    val g = gg[x].toInt()
                    val rVal = if (rr[x] < 0) g else rr[x].toInt()
                    val bVal = if (bb[x] < 0) g else bb[x].toInt()
                    packRgb(rVal, g, bVal, rr[x] >= 0 && bb[x] >= 0)
                }
            }
            return
        }

        fun yuvPx(y: Short, u: Short, v: Short): Int {
            if (y < 0) return -1
            val (rVal, gVal, bVal) = yuvToRgb(y.toInt(), ch(u), ch(v))
            return packRgb(rVal, gVal, bVal, u >= 0 && v >= 0)
        }

        if (m.linesPerSync == 2) {
            val y1 = row(SstvMode.Comp.Y, k) ?: return
            val y2 = row(SstvMode.Comp.Y2, k) ?: return
            val v = row(SstvMode.Comp.V, k) ?: return
            val u = row(SstvMode.Comp.U, k) ?: return
            put(2 * k, k) { yuvPx(y1[it], u[it], v[it]) }
            put(2 * k + 1, k) { yuvPx(y2[it], u[it], v[it]) }
            return
        }

        val u72 = row(SstvMode.Comp.U, k)
        val v72 = row(SstvMode.Comp.V, k)
        val y72 = row(SstvMode.Comp.Y, k)
        if (u72 != null && v72 != null && y72 != null) {
            put(k, k) { yuvPx(y72[it], u72[it], v72[it]) }
            return
        }

        // Robot 36
        val none = ShortArray(w) { -1 }
        for (kk in intArrayOf(k, k xor 1)) {
            if (kk >= m.syncCount) continue
            val y = row(SstvMode.Comp.Y, kk) ?: continue
            val c0 = row(SstvMode.Comp.C, kk) ?: continue
            val mate = row(SstvMode.Comp.C, kk xor 1) ?: none
            val isV = chromaIsV[kk] ?: (kk % 2 == 0)
            val v = if (isV) c0 else mate
            val u = if (isV) mate else c0
            put(kk, kk) { yuvPx(y[it], u[it], v[it]) }
        }
    }

    private fun inpaint(m: SstvMode, lines: Int) {
        val cur = current ?: return
        val w = m.width
        for (x in 0 until w) {
            var y = 0
            while (y < lines) {
                if (valid[y * w + x]) {
                    y++
                    continue
                }
                var e = y
                while (e < lines && !valid[e * w + x]) e++
                val a = y - 1
                val bLine = e
                if (a >= 0 && bLine < lines && bLine - a - 1 <= 3) {
                    for (yy in y until e) {
                        val t = (yy - a).toDouble() / (bLine - a).toDouble()
                        for (c in 0 until 3) {
                            val pa = (cur.rgba[(a * w + x) * 4 + c].toInt() and 0xFF).toDouble()
                            val pb = (cur.rgba[(bLine * w + x) * 4 + c].toInt() and 0xFF).toDouble()
                            cur.rgba[(yy * w + x) * 4 + c] = (pa + (pb - pa) * t).roundToInt().toByte()
                        }
                    }
                }
                y = e
            }
        }
    }

    private fun finalizeImage() {
        val m = mode ?: run { reset(); return }
        val cur = current ?: run { reset(); return }
        processQueue(true)
        if (!topKnown) {
            val sh = alignShift(m)
            if (sh != 0) {
                for (a in anchors) a.k -= sh
                for (rn in runs) rn.k -= sh
                clearLines(m)
                var i = 0
                while (i < cur.rgba.size) {
                    cur.rgba[i] = MISSING_GRAY
                    cur.rgba[i + 1] = MISSING_GRAY
                    cur.rgba[i + 2] = MISSING_GRAY
                    i += 4
                }
                nextK = m.syncCount
                cur.endAligned = true
            }
        }
        val n = min(nextK, m.syncCount)
        for (k in 0 until n) sampleLine(m, k)
        for (k in 0 until n) composeLine(m, k)
        cur.lines = min(m.height, n * m.linesPerSync)
        if (enhance) inpaint(m, cur.lines)
        var okCnt = 0
        var firstGot = -1
        var lastGot = -1
        for (k in 0 until n) {
            if (rowOK[k]) {
                okCnt++
                if (firstGot < 0) firstGot = k
                lastGot = k
            }
        }
        cur.received = okCnt * m.linesPerSync
        cur.done = true
        cur.startSample = lineStart(0).roundToInt()
        cur.endSample = lineStart(m.syncCount).roundToInt()
        cur.heardStartSample = lineStart(if (firstGot >= 0) firstGot else 0).roundToInt()
        cur.heardEndSample = lineStart((if (lastGot >= 0) lastGot else max(0, n - 1)) + 1).roundToInt()
        val finished = cur
        reset()
        if (keepable(finished)) onFinish?.invoke(finished)
    }

    private fun reset() {
        mode = null
        current = null
        planes.clear()
        anchors.clear()
        segs.clear(); segs.add(0)
        runs.clear()
        queue.clear()
        slipCand = null
        nextK = 0
        rowOK = BooleanArray(0)
        pulses.clear()
        lookFrom = produced
    }

    private fun trim() {
        var keepFrom = produced - (sampleRate * (if (mode == null) 130.0 else 2.0)).toInt()
        val m = mode
        if (m != null) keepFrom = min(keepFrom, (lineStart(0) - ms(m.periodMs) * 2.0).toInt())
        keepFrom = min(keepFrom, smAt - half - 2)
        if (visCand.isNotEmpty()) keepFrom = min(keepFrom, visCand.first() - (sampleRate * 0.12).toInt())
        val ht = hdrT
        if (ht != null) keepFrom = min(keepFrom, (ht - sampleRate * 2.0).toInt())
        val drop = keepFrom - base
        if (drop > (sampleRate * 5.0).toInt() && drop < fLen) {
            val remain = fLen - drop
            System.arraycopy(fBuf, drop, fBuf, 0, remain)
            System.arraycopy(okBuf, drop, okBuf, 0, remain)
            System.arraycopy(wtBuf, drop, wtBuf, 0, remain)
            fLen = remain
            base += drop
            val cut = base + (sampleRate * 0.002).toInt()
            val idx = pulses.indexOfFirst { it.start >= cut }
            if (idx > 0) pulses.subList(0, idx).clear()
            else if (idx < 0) pulses.clear()
        }
    }

    companion object {
        private const val FLOOR_ABS = 60f
        private const val FLOOR_REL = 0.06f
        private const val MISSING_GRAY: Byte = 40

        fun keepable(img: SstvImage): Boolean = img.received >= max(4, img.mode.height / 60)

        fun smooth(r: ShortArray, radius: Int = 1): ShortArray {
            val o = r.copyOf()
            for (x in r.indices) {
                if (r[x] < 0) continue
                var s = 0
                var n = 0
                for (d in -radius..radius) {
                    val i = x + d
                    if (i !in r.indices || r[i] < 0) continue
                    val w = if (radius == 1 && d == 0) 2 else 1
                    s += w * r[i]
                    n += w
                }
                o[x] = ((s + n / 2) / n).toShort()
            }
            return o
        }

        fun median3(r: ShortArray): ShortArray {
            val o = r.copyOf()
            for (x in 1 until max(1, r.size - 1)) {
                if (r[x] >= 0 && r[x - 1] >= 0 && r[x + 1] >= 0) {
                    val a = r[x - 1].toInt()
                    val b = r[x].toInt()
                    val c = r[x + 1].toInt()
                    o[x] = max(min(a, b), min(max(a, b), c)).toShort()
                }
            }
            return o
        }

        fun yuvToRgb(y: Int, u: Int, v: Int): Triple<Int, Int, Int> {
            val yy = 298.082 * (y - 16)
            val uu = (u - 128).toDouble()
            val vv = (v - 128).toDouble()
            fun clamp(x: Double): Int = max(0, min(255, (x / 256.0).roundToInt()))
            return Triple(
                clamp(yy + 408.583 * vv),
                clamp(yy - 100.291 * uu - 208.120 * vv),
                clamp(yy + 516.411 * uu)
            )
        }
    }
}
