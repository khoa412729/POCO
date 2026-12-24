package com.mobilemcp.pro.home

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The four ways into the phone, with their places around the sphere and the side of the sphere each one holds. */
internal enum class Way(val x: Float, val y: Float, val sx: Float, val sy: Float) {
    REMOTE(52f, 118f, -0.66f, -0.56f), SCREEN(338f, 118f, 0.66f, -0.56f),
    ADB(52f, 354f, -0.66f, 0.56f), DEBIAN(338f, 354f, 0.66f, 0.56f)
}

internal enum class Kind { SPHERE, EMBLEM, GLYPH, DUST }

/** The signs the shards can form: the four ways first, in their order, then the pages. */
internal enum class Sign { REMOTE, SCREEN, ADB, DEBIAN, JOBS, TOOLS, SETTINGS, APPS, FILES }

/** What the shards should form: the sphere, an emblem with one petal per step, the sign of one way, or a heap of dust. */
internal data class Shape(val kind: Kind, val way: Way? = null, val petals: Int = 1, val done: Int = 0,
    val current: Int = -1, val broken: Boolean = false, val small: Boolean = false, val page: Sign? = null)

/** The same numbers every time, so a stone or an emblem never changes between two looks. */
internal class Seeded(private var s: Int) {
    fun next(): Float {
        s += 0x6D2B79F5
        var x = (s xor (s ushr 15)) * (1 or s)
        x = (x + (x xor (x ushr 7)) * (61 or x)) xor x
        return min(0.9999999f, ((x xor (x ushr 14)).toLong() and 0xffffffffL).toFloat() / 4294967296f)
    }
}

internal const val TAU = (PI * 2).toFloat()

/** Colours packed premultiplied, in the byte order the graphics chip reads. */
internal fun pack(r: Float, g: Float, b: Float, a: Float = 1f): Int =
    ((a * 255).toInt() shl 24) or ((b * a).toInt() shl 16) or ((g * a).toInt() shl 8) or (r * a).toInt()

/** Sixty-four hues of sixteen brightnesses each. */
private fun table(vararg stops: IntArray) = IntArray(1024) { i ->
    val f = (i shr 4) / 64f * stops.size
    val a = stops[f.toInt()]; val b = stops[(f.toInt() + 1) % stops.size]
    val l = i and 15; val e = 0.14f + l / 15f * 1.02f; val w = max(0, l - 12) / 3f * 0.6f
    val c = FloatArray(3) { q -> val v = min(255f, (a[q] + (b[q] - a[q]) * (f % 1)) * e); v + (255 - v) * w }
    pack(c[0], c[1], c[2])
}
internal val PEARL = table(intArrayOf(255, 248, 236), intArrayOf(255, 188, 212), intArrayOf(204, 200, 255),
    intArrayOf(150, 220, 255), intArrayOf(176, 246, 226), intArrayOf(250, 244, 200), intArrayOf(255, 214, 176))
internal val GOLD = table(intArrayOf(255, 208, 104), intArrayOf(226, 158, 52), intArrayOf(255, 236, 178), intArrayOf(240, 184, 84))

/** One shard of an emblem of [n] petals: its petal, distance from the middle and angle, written to [out]. */
internal fun petal(i: Int, n: Int, q: Float, a: Float, out: FloatArray) {
    val p = i % n; val r = 0.17f + 0.83f * sqrt(q)
    val w = if (n == 1) 1f else sin(PI.toFloat() * min(1f, (r - 0.17f) / 0.83f * 0.86f + 0.1f)).pow(0.55f)
    out[0] = p.toFloat(); out[1] = r
    out[2] = -TAU / 4 + p * TAU / n + (if (n == 1) a * TAU / 2 else a * TAU / 2 / n * 0.84f * w)
}

/**
 * Mother-of-pearl on a cut emerald. Holds the shards, moves them, and writes one frame as coloured quads
 * that the graphics chip draws in a single call. Knows nothing of Android. Units: 390 across.
 */
internal class PearlScene {
    companion object {
        const val W = 390f; const val CX = 195f; const val CY = 252f; const val R = 106f
        const val N = 1250; const val QUADS = 1800
        /** A quad is four corners of five numbers: x, y, u, v and the colour. */
        const val STRIDE = 20
        const val GROUND_H = 680f
        private val SIDES = arrayOf(Triple(-1500f, 0f, 3f), Triple(1f, 1900f, 4f))
        const val FLAT = 9f
        /** Seconds of quiet before the scene rests. */
        const val REST = 4f
        private val JADE = ramp(64, floatArrayOf(0f, 1f, 26f, 19f), floatArrayOf(0.2f, 2f, 64f, 45f), floatArrayOf(0.42f, 3f, 116f, 78f),
            floatArrayOf(0.66f, 22f, 174f, 116f), floatArrayOf(0.85f, 122f, 230f, 180f), floatArrayOf(1f, 226f, 255f, 238f))
        private val WIRE = Array(32) { i ->
            val v = i / 31f; val a = floatArrayOf(122f, 92f, 32f); val b = floatArrayOf(226f, 176f, 82f); val c = floatArrayOf(255f, 243f, 206f)
            if (v < 0.6f) FloatArray(3) { a[it] + (b[it] - a[it]) * v / 0.6f } else FloatArray(3) { b[it] + (c[it] - b[it]) * (v - 0.6f) / 0.4f }
        }
        /** Half width, half height, corner and depth of each cut, from the table outwards. */
        private val TIERS = arrayOf(floatArrayOf(126f, 134f, 50f, 3f), floatArrayOf(156f, 172f, 62f, 7f), floatArrayOf(190f, 214f, 76f, 12f),
            floatArrayOf(232f, 266f, 94f, 18f), floatArrayOf(290f, 336f, 120f, 25f), floatArrayOf(380f, 440f, 160f, 34f), floatArrayOf(640f, 900f, 260f, 44f))
        /** The cuts on the far side of the stone, seen through the table. */
        private val DEEP = arrayOf(floatArrayOf(92f, 98f, 37f, 8f), floatArrayOf(58f, 62f, 24f, 18f), floatArrayOf(26f, 28f, 11f, 28f))
        private val FX = floatArrayOf(1f, 0.7f, 0f, -0.7f, -1f, -0.7f, 0f, 0.7f)
        private val FY = floatArrayOf(0f, 0.7f, 1f, 0.7f, 0f, -0.7f, -1f, -0.7f)
        private fun ramp(n: Int, vararg s: FloatArray) = IntArray(n) { i ->
            val v = i / (n - 1f); var k = 0; while (k < s.size - 2 && v > s[k + 1][0]) k++
            val u = (v - s[k][0]) / (s[k + 1][0] - s[k][0]); fun c(q: Int) = s[k][q] + (s[k + 1][q] - s[k][q]) * u
            pack(c(1), c(2), c(3))
        }
    }

    private class Petals(val p: IntArray, val r: FloatArray, val x: FloatArray, val y: FloatArray)

    var shape = Shape(Kind.SPHERE); set(value) { if (value != field) wake(); field = value }
    /** Ways that do not work now. Their side of the sphere breaks off as gold. */
    val off = BooleanArray(Way.values().size)
    /** Ways something is using now. Their streams run fast. */
    val atWork = BooleanArray(Way.values().size)
    /** Points of each sign, as x, y pairs around the middle. */
    var glyphs: Array<FloatArray> = emptyArray()
    /** Where the finished emblem flies to, from the middle. */
    var homeX = -146f; var homeY = 436f
    /** Where the sign of an open page stands, from the middle, and its size. */
    var signX = 130f; var signY = -140f; var signSize = 0.34f
    var touchX = 0f; var touchY = 0f; var touching = false; var dragging = false
    var lightToX = -0.35f; var lightToY = -0.5f
    /** Seconds since the running step began; only used to gather its shards. */
    var stepSeconds = 0f

    /** Seconds since anything last happened here. When that grows long the scene rests: it slows down and needs fewer frames. */
    private var quiet = 0f; private var pace = 1f
    /** Frames a second the scene needs now; 0 asks for all the screen can show. */
    val need get() = if (quiet < REST) 0 else if (busy) 60 else 30
    private val busy get() = shape.current >= 0 || atWork.any { it }
    /** Keeps the scene lively for at least [seconds]. */
    fun wake(seconds: Float = REST) { quiet = min(quiet, REST - seconds) }
    fun ways(closed: BooleanArray, used: BooleanArray) {
        if (!closed.contentEquals(off) || !used.contentEquals(atWork)) wake()
        closed.copyInto(off); used.copyInto(atWork)
    }

    val data = IntArray(QUADS * STRIDE)
    var used = 0; private set

    private var t = 0f; private var yaw = 0.4f; private var pitch = 0.28f; private var vy = 0f; private var vp = 0f
    private var lx = lightToX; private var ly = lightToY; private var dim = 1f; private var glint = -1f
    private val x = FloatArray(N); private val y = FloatArray(N); private val z = FloatArray(N)
    private val vx = FloatArray(N); private val vY = FloatArray(N); private val vz = FloatArray(N)
    private val a = FloatArray(N); private val b = FloatArray(N); private val c = FloatArray(N)
    private val k = FloatArray(N); private val g = FloatArray(N)
    private val q = FloatArray(N); private val r = FloatArray(N); private val o = FloatArray(N); private val m = FloatArray(N)
    private val dx = FloatArray(N); private val dy = FloatArray(N); private val dz = FloatArray(N)
    private val poly = FloatArray(N * 8); private val out = FloatArray(N * 8); private val ink = IntArray(N); private val order = IntArray(N)
    private val tiers = Array(TIERS.size + DEEP.size) { FloatArray(16) }
    private val leaves = HashMap<Int, Petals>()

    init {
        val rnd = Seeded(20)
        for (i in 0 until N) {
            val h = 1 - 2 * (i + 0.5f) / N; val s = sqrt(1 - h * h); val w = i * 2.399963f
            dx[i] = cos(w) * s; dy[i] = h; dz[i] = sin(w) * s
            q[i] = rnd.next(); r[i] = rnd.next(); o[i] = rnd.next(); m[i] = rnd.next()
            x[i] = (rnd.next() - 0.5f) * 520; y[i] = (rnd.next() - 0.5f) * 700; z[i] = (rnd.next() - 0.5f) * 300; c[i] = -1f
            val turn = rnd.next() * TAU; val size = 4.3f + rnd.next() * 3.4f
            for (e in 0 until 4) {
                val an = turn + (e + (rnd.next() - 0.5f) * 0.55f) * TAU / 4; val l = size * (0.82f + rnd.next() * 0.4f)
                poly[i * 8 + e * 2] = cos(an) * l; poly[i * 8 + e * 2 + 1] = sin(an) * l
            }
        }
    }

    private fun leaf(n: Int) = leaves.getOrPut(n) {
        val e = FloatArray(3); val s = Petals(IntArray(N), FloatArray(N), FloatArray(N), FloatArray(N))
        for (i in 0 until N) { petal(i, n, q[i], r[i] * 2 - 1, e); s.p[i] = e[0].toInt(); s.r[i] = e[1]; s.x[i] = cos(e[2]); s.y[i] = sin(e[2]) }
        s
    }

    /** Throws the shards outwards; they find their places again. */
    fun pulse(force: Float) {
        for (i in 0 until N) {
            val l = max(1f, sqrt(x[i] * x[i] + y[i] * y[i] + z[i] * z[i])); val f = force * (0.4f + o[i]) / l
            vx[i] += x[i] * f; vY[i] += y[i] * f; vz[i] += z[i] * f
        }
        glint = 0f
    }

    fun drag(ddx: Float, ddy: Float) {
        yaw -= ddx * 0.009f; pitch = (pitch + ddy * 0.009f).coerceIn(-1.2f, 1.2f); vy = -ddx * 0.004f; vp = ddy * 0.002f
    }

    /** One step of [dt] sixtieths of a second. With [snap] every shard goes straight to its place. A slow screen may have taken more [seconds] than it moves. */
    fun move(dt: Float, snap: Boolean = false, seconds: Float = dt / 60) {
        val f = shape; val flat = f.kind != Kind.SPHERE; val broken = off.any { it }
        if (touching || dragging || glint >= 0) quiet = 0f else quiet += seconds
        pace += ((if (need == 30) 0.5f else 1f) - pace) * min(1f, 0.03f * dt)
        t += dt / 60 * pace; stepSeconds += dt / 60
        val ease = min(1f, 0.08f * dt); lx += (lightToX - lx) * ease; ly += (lightToY - ly) * ease
        dim += ((if (f.kind == Kind.DUST) 0.34f else 1f) - dim) * min(1f, if (snap) 1f else 0.06f * dt)
        if (!dragging) {
            if (flat || broken) {
                val y0 = Math.round(yaw / TAU) * TAU + (if (flat) lx * 0.38f else sin(t * 0.5f) * 0.2f); val p0 = if (flat) -ly * 0.3f else 0.1f
                yaw += (y0 - yaw) * min(1f, 0.07f * dt); pitch += (p0 - pitch) * min(1f, 0.07f * dt)
            } else { yaw += (0.0045f * pace + vy) * dt; pitch += vp * dt + (0.28f - pitch) * 0.01f * dt }
        }
        vy *= 0.95f.pow(dt); vp *= 0.92f.pow(dt)
        val damp = 0.85f.pow(dt); val lf = if (f.kind == Kind.EMBLEM) leaf(max(1, f.petals)) else null
        val share = 0.9f * (1 - exp(-stepSeconds / 1.6f)); val glyph = (f.page?.ordinal ?: f.way?.ordinal)?.let { glyphs.getOrNull(it) }?.takeIf { it.isNotEmpty() }
        val gone = f.way != null && off[f.way.ordinal]
        for (i in 0 until N) {
            var px: Float; var py: Float; var pz: Float; var na: Float; var nb: Float; var nc: Float; var size = 1f; var gold = 0f
            val qi = q[i]; val ri = r[i]; val oi = o[i]; val u = m[i]
            when {
                f.kind == Kind.DUST -> {
                    px = (qi + ri + oi - 1.5f) * 84; val h = max(3f, 46 * (1 - (px / 112) * (px / 112)))
                    py = 128 - u * h; pz = dz[i] * 34; na = dx[i] * 0.5f; nb = -0.8f; nc = -0.5f; size = 0.8f
                }
                f.kind == Kind.GLYPH && glyph != null -> {
                    val p = i % (glyph.size / 2) * 2
                    px = glyph[p] + (qi - 0.5f) * 5; py = glyph[p + 1] + (ri - 0.5f) * 5; pz = (oi - 0.5f) * 20
                    na = px / 210 + (u - 0.5f) * 0.5f; nb = py / 210 + (qi - 0.5f) * 0.5f; nc = -1f; size = 0.86f
                    if (gone) { gold = 1f; py += max(0f, sin(t * 0.9f + px * 0.05f)) * 5 * oi }
                    if (f.page != null) { px = px * signSize + signX; py = py * signSize + signY; pz *= signSize; size = signSize * 1.15f }
                }
                lf != null -> {
                    val s = if (f.small) 26f else 128f; val e0 = lf.p[i]; val e1 = lf.r[i]; val ex = lf.x[i]; val ey = lf.y[i]
                    px = ex * e1 * s; py = ey * e1 * s; pz = (e1 * e1 * 26 - 14) * s / 128
                    na = ex * 0.42f + (u - 0.5f) * 0.4f; nb = ey * 0.42f + (oi - 0.5f) * 0.4f; nc = -1f; size = if (f.small) 0.3f else 0.92f
                    if (f.small) { px += homeX; py += homeY }
                    else if (e0 >= f.done) {
                        if (e0 == f.current && u > share) {
                            val an = t * (1.5f + oi) + ri * TAU; val mid = -TAU / 4 + e0 * TAU / f.petals; val far = s * (0.62f + 0.36f * qi)
                            px = cos(mid) * far + cos(an) * (12 + 22 * oi); py = sin(mid) * far + sin(an) * (12 + 22 * qi); pz = -30 + sin(an * 1.3f) * 40
                            na = cos(an); nb = sin(an); nc = -0.6f; size = 0.6f
                        } else if (f.broken) {
                            gold = 1f; size = 0.72f; px *= 1.04f + oi * 0.2f; py = py * (1.04f + oi * 0.2f) + sin(t + qi * 9) * 4; na += sin(t + ri * 9) * 0.7f
                        } else if (e0 != f.current) { gold = 2f; size = 0.32f }
                    }
                }
                else -> {
                    val rr = R * (1 + 0.02f * sin(t * 1.3f + dy[i] * 3 + oi * 1.5f)); na = dx[i]; nb = dy[i]; nc = dz[i]; px = na * rr; py = nb * rr; pz = nc * rr
                    if (broken) for (way in Way.values()) if (off[way.ordinal]) {
                        val d = na * way.sx + nb * way.sy - nc * 0.5f
                        if (d > 0.7f) {
                            val far = R * (1.1f + u * 0.36f); val dr = 0.7f + oi
                            px = way.sx * far + (na - way.sx * d) * R * 0.8f + sin(t * dr + ri * 9) * 5
                            py = way.sy * far + (nb - way.sy * d) * R * 0.8f + cos(t * dr * 0.8f + qi * 9) * 7
                            pz = -0.5f * far + (nc + 0.5f * d) * R * 0.95f
                            na += sin(t * dr + ri * 7) * 0.9f; nb += cos(t * dr + qi * 7) * 0.9f; gold = 1f; size = 0.82f
                            break
                        }
                    }
                }
            }
            if (snap) { x[i] = px; y[i] = py; z[i] = pz; a[i] = na; b[i] = nb; c[i] = nc; k[i] = size; g[i] = gold; continue }
            val st = (0.013f + 0.034f * oi) * dt; val turn = min(1f, 0.09f * dt)
            vx[i] = (vx[i] + (px - x[i]) * st) * damp; vY[i] = (vY[i] + (py - y[i]) * st) * damp; vz[i] = (vz[i] + (pz - z[i]) * st) * damp
            x[i] += vx[i] * dt; y[i] += vY[i] * dt; z[i] += vz[i] * dt
            a[i] += (na - a[i]) * turn; b[i] += (nb - b[i]) * turn; c[i] += (nc - c[i]) * turn; k[i] += (size - k[i]) * turn; g[i] += (gold - g[i]) * turn
        }
        if (glint >= 0) { glint += 0.022f * dt; if (glint > 1.4f) glint = -1f }
    }

    private fun corner(n: Int, px: Float, py: Float, u: Float, v: Float, colour: Int) {
        data[n] = px.toRawBits(); data[n + 1] = py.toRawBits(); data[n + 2] = u.toRawBits(); data[n + 3] = v.toRawBits(); data[n + 4] = colour
    }
    private fun quad(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, colour: Int) {
        val n = used * STRIDE; if (n >= data.size) return
        corner(n, x0, y0, FLAT, 0f, colour); corner(n + 5, x1, y1, FLAT, 0f, colour); corner(n + 10, x2, y2, FLAT, 0f, colour); corner(n + 15, x3, y3, FLAT, 0f, colour); used++
    }
    private fun box(px: Float, py: Float, w: Float, h: Float, from: Float, to: Float, colour: Int) {
        val n = used * STRIDE; if (n >= data.size) return
        corner(n, px, py, from, from, colour); corner(n + 5, px + w, py, to, from, colour)
        corner(n + 10, px + w, py + h, to, to, colour); corner(n + 15, px, py + h, from, to, colour); used++
    }
    private fun glow(px: Float, py: Float, rad: Float, cr: Float, cg: Float, cb: Float, alpha: Float, add: Boolean) {
        val v = pack(cr, cg, cb, min(1f, alpha)); box(px - rad, py - rad, rad * 2, rad * 2, -1f, 1f, if (add) v and 0xFFFFFF else v)
    }
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, alpha: Float, v: Float) {
        val l = max(0.001f, hypot(x1 - x0, y1 - y0)); val nx = (y1 - y0) / l * w / 2; val ny = -(x1 - x0) / l * w / 2; val e = WIRE[(v * 31).toInt().coerceIn(0, 31)]
        quad(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny, pack(e[0], e[1], e[2], alpha * (0.35f + 0.65f * dim)))
    }
    private fun place(p: FloatArray, tier: FloatArray, ox: Float, oy: Float) {
        val w = tier[0]; val h = tier[1]; val n = tier[2]
        for (s in 0 until 8) {
            val right = s == 0 || s == 1 || s == 2 || s == 7; val low = s in 1..4; val side = s % 4 < 2
            val ax = if (side) w else w - n; val ay = if (side) h - n else h
            p[s * 2] = ox + (if (right) ax else -ax); p[s * 2 + 1] = oy + (if (low) ay else -ay)
        }
    }
    private fun jade(v: Float) = JADE[(v * dim * 63).toInt().coerceIn(0, 63)]

    /** The ground is one great emerald seen from above: a step cut whose tiers sit at different depths. */
    private fun stone() {
        val l = max(0.001f, hypot(lx, ly)); val far = min(1f, l); val ux = lx / l; val uy = ly / l; val n = TIERS.size
        for (j in 0 until n) place(tiers[j], TIERS[j], CX + lx * TIERS[j][3], CY + ly * TIERS[j][3])
        for (j in DEEP.indices) place(tiers[n + j], DEEP[j], CX - lx * DEEP[j][3], CY - ly * DEEP[j][3])
        for (j in n - 2 downTo 0) for (s in 0 until 8) {
            val hit = max(0f, (FX[s] * ux + FY[s] * uy) * (if (j % 2 == 1) -1 else 1) * far); val h2 = hit * hit
            val v = min(if (j < 3) 0.56f else 0.9f, 0.25f + 0.085f * sin(s * 2.4f + j * 1.9f) + 0.18f * hit + 0.4f * h2 * h2 * h2 * hit) +
                (if (glint >= 0) 0.2f * max(0f, 1 - abs(glint * 5 - j) * 1.1f) else 0f)
            band(tiers[j], tiers[j + 1], s, jade(v))
            // A window wider than the stone sees its outermost sides go on.
            if (j == n - 2 && s % 4 == 0) { val edge = tiers[j + 1][s * 2]; val out = if (s == 0) 1900f else -1500f; quad(edge, -900f, out, -900f, out, 3000f, edge, 3000f, jade(v)) }
        }
        // The far side slides against the near side, which is what makes the stone deep.
        for (j in 0..DEEP.size) for (s in 0 until 8) {
            val hit = max(0f, -(FX[s] * ux + FY[s] * uy) * (if (j % 2 == 1) -1 else 1) * far); val h2 = hit * hit
            val v = min(0.5f, 0.13f + 0.035f * j + 0.05f * sin(s * 3.1f + j * 2.3f) + 0.2f * hit + 0.16f * h2 * h2 * h2)
            band(if (j == 0) tiers[0] else tiers[n + j - 1], if (j < DEEP.size) tiers[n + j] else null, s, jade(v))
        }
        for (j in 0 until n - 1) for (s in 0 until 8) {
            val e = (s + 1) % 8; val p = tiers[j]; val v = abs(FX[s] * ux + FY[s] * uy) * far
            line(p[s * 2], p[s * 2 + 1], p[e * 2], p[e * 2 + 1], if (j > 0) 1f else 1.3f, if (j > 0) 0.3f + v * 0.2f else 0.85f, 0.35f + v * 0.65f)
            line(p[s * 2], p[s * 2 + 1], tiers[j + 1][s * 2], tiers[j + 1][s * 2 + 1], 0.9f, 0.2f, 0.5f)
        }
    }
    private fun band(p: FloatArray, e: FloatArray?, s: Int, colour: Int) {
        val n = (s + 1) % 8; val mx = CX - lx * 34; val my = CY - ly * 34
        quad(p[s * 2], p[s * 2 + 1], p[n * 2], p[n * 2 + 1], e?.get(n * 2) ?: mx, e?.get(n * 2 + 1) ?: my, e?.get(s * 2) ?: mx, e?.get(s * 2 + 1) ?: my, colour)
    }

    /** Writes the frame to [data], back to front. */
    fun draw() {
        used = 0; val f = shape; val dust = f.kind == Kind.DUST; val focus = f.way; val lost = focus != null && off[focus.ordinal]
        stone()
        val gx = -30 + lx * 10; val gy = -30 + ly * 8; val base = pack(4f, 46f, 34f, 0.97f)
        quad(-900f, -900f, 1900f, -900f, 1900f, gy, -900f, gy, pack(3f, 38f, 28f, 0.82f))
        box2(gx, gy, W + 60, GROUND_H, 0xFFFFFFFF.toInt())
        // Beyond the picture its edge goes on, so the dark at the foot reaches the sides of a wider window.
        for ((x0, x1, u) in SIDES) { val n = used * STRIDE; val white = 0xFFFFFFFF.toInt(); val l = if (x0 < 0) x0 else gx + W + 60; val r = if (x0 < 0) gx else x1; corner(n, l, gy, u, 3f, white); corner(n + 5, r, gy, u, 3f, white); corner(n + 10, r, gy + GROUND_H, u, 4f, white); corner(n + 15, l, gy + GROUND_H, u, 4f, white); used++ }
        quad(-1500f, gy + GROUND_H, 1900f, gy + GROUND_H, 1900f, 3000f, -1500f, 3000f, base)
        val broken = f.kind == Kind.SPHERE && off.any { it }
        if (f.page != null) { shards(false, true); return }
        glow(CX, CY, 190f, 10f, 170f, 110f, (if (dust) 0.03f else 0.3f + 0.05f * sin(t * 1.3f)) * (if (broken || lost) 0.7f else 1.5f), true)
        val warn = 0.62f + 0.14f * sin(t * 2.2f)
        if (lost) glow(CX, CY, 170f, 196f, 22f, 44f, warn, false)
        else if (broken) for (w in Way.values()) if (off[w.ordinal]) glow(w.x + (if (w.sx < 0) 22 else -22), w.y + (if (w.sy < 0) 34 else -34), 128f, 196f, 22f, 44f, warn, false)
        if (!dust) for (w in Way.values()) stream(w)
        shards(dust, f.small)
    }
    private fun box2(px: Float, py: Float, w: Float, h: Float, colour: Int) = box(px, py, w, h, 3f, 4f, colour)

    /** Pearl flowing along a way; gold that falls short where the way is closed. */
    private fun stream(w: Way) {
        val out = off[w.ordinal]; val ex = CX - w.x; val ey = CY - w.y; val l = hypot(ex, ey); val ux = ex / l; val uy = ey / l
        val from = if (ey > 0) 58f else 34f; val len = l - from - R + 6; val bow = if (w == Way.REMOTE || w == Way.DEBIAN) 7f else -7f; val pace = if (out) 0.1f else if (atWork[w.ordinal]) 0.75f else 0.16f
        for (e in 0 until 11) {
            val u = (e / 11f + t * pace) % 1f; val h = if (out) u * 0.5f else u; val bend = sin(h * TAU / 2) * bow
            val px = w.x + ux * (from + h * len) - uy * bend; val py = w.y + uy * (from + h * len) + ux * bend + (if (out) u * u * 34 else 0f); val s = (1.5f + 1.4f * sin(e * 5.1f + 1)) * (if (atWork[w.ordinal]) 1.7f else 1f)
            val v = (if (out) GOLD else PEARL)[((e * 9 + (t * 14).toInt()) and 63) * 16 + 13]; val al = sin(u * TAU / 2) * 0.95f
            quad(px - s, py, px, py - s, px + s, py, px, py + s, pack((v and 255).toFloat(), (v shr 8 and 255).toFloat(), (v shr 16 and 255).toFloat(), al))
        }
    }

    private fun shards(dust: Boolean, small: Boolean) {
        val cY = cos(yaw); val sY = sin(yaw); val cP = cos(pitch); val sP = sin(pitch); val l = sqrt(lx * lx + ly * ly + 0.64f)
        val lX = lx / l; val lY = ly / l; val lZ = -0.8f / l; val tint = lx * 0.55f + ly * 0.35f + t * 0.012f + 8; var head = 0; var tail = N
        for (i in 0 until N) {
            val x1 = x[i] * cY + z[i] * sY; val z1 = z[i] * cY - x[i] * sY; val y1 = y[i] * cP - z1 * sP; val z2 = z1 * cP + y[i] * sP
            val a1 = a[i] * cY + c[i] * sY; val e1 = c[i] * cY - a[i] * sY; val b1 = b[i] * cP - e1 * sP; val e2 = e1 * cP + b[i] * sP
            val d = max(0.0001f, sqrt(a1 * a1 + b1 * b1 + e2 * e2)); val na = a1 / d; val nb = b1 / d; val nc = e2 / d
            val back = nc > 0.05f; val f = 600 / (600 + z2); var px = CX + x1 * f; var py = CY + y1 * f; var up = 0f
            if (touching && !small) {
                val hx = px - touchX; val hy = py - touchY; val h2 = hx * hx + hy * hy
                if (h2 < 3844) { val h = sqrt(h2); up = 1 - h / 62; px += hx / (h + 1) * up * 15; py += hy / (h + 1) * up * 15 }
            }
            val lit = max(0f, na * lX + nb * lY + nc * lZ); val l2 = lit * lit; val l4 = l2 * l2
            var v = if (back) 1.5f + o[i] * 1.5f else 3 + lit * 8 + l4 * l4 * l4 * l2 * 5 + (o[i] - 0.5f) * 2.6f + up * 5
            if (glint >= 0) { val w = abs((px - CX + (py - CY) * 0.6f) / 300 + 0.5f - glint); if (w < 0.12f) v += (0.12f - w) * 70 }
            if (dust) v *= 0.72f
            if (g[i] > 1.5f) v = 7 + o[i] * 3
            val hue = (na * 0.62f + nb * 0.5f + q[i] * 0.22f + tint) % 1f
            ink[i] = (if (g[i] > 0.5f) GOLD else PEARL)[(hue * 64).toInt().coerceIn(0, 63) * 16 + v.toInt().coerceIn(0, 15)]
            var wx = -nc; var wz = na; val wl = max(0.0001f, sqrt(wx * wx + wz * wz)); wx /= wl; wz /= wl
            val ux = nb * wz; val uy = nc * wx - na * wz; val s = k[i] * f * (1 + up * 0.35f); val at = i * 8
            for (j in 0 until 8 step 2) { val p = poly[at + j] * s; val n = poly[at + j + 1] * s; out[at + j] = px + wx * p + ux * n; out[at + j + 1] = py + uy * n }
            if (back) order[head++] = i else order[--tail] = i
        }
        for (j in 0 until N) { val i = order[j]; val p = i * 8; quad(out[p], out[p + 1], out[p + 2], out[p + 3], out[p + 4], out[p + 5], out[p + 6], out[p + 7], ink[i]) }
    }
}
