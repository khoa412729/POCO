package com.mobilemcp.pro.home

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import androidx.core.graphics.PathParser
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Shows [PearlScene] on the graphics chip, and turns touch and tilt into light and movement. It draws at the screen's own rate
 * while anything happens; left alone, it draws only the frames the scene still needs, so an open app costs less battery.
 */
internal class PearlView(context: Context, attrs: AttributeSet? = null) : GLSurfaceView(context, attrs), GLSurfaceView.Renderer, SensorEventListener {
    private val scene = PearlScene()
    private val still = !ValueAnimator.areAnimatorsEnabled()
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val buffer: IntBuffer = ByteBuffer.allocateDirect(scene.data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
    private val index = ByteBuffer.allocateDirect(PearlScene.QUADS * 12).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
        for (v in 0 until PearlScene.QUADS * 4 step 4) for (c in intArrayOf(0, 1, 2, 0, 2, 3)) put((v + c).toShort())
        position(0)
    }
    /** Pixels per scene unit, and where the scene's corner stands. */
    private var scale = 1f; private var left = 0f; private var top = 0f
    /** Where the picture is on its way to; it glides there so nothing jumps when the room changes. */
    private var goal: FloatArray? = null
    private var place = 0; private var last = 0L; private var frames = 0; private var since = 0L
    private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f; private var moved = false; private var rolled = 0f
    var onCore: () -> Unit = {}
    var onRoll: () -> Unit = {}
    /** Frames a second, and whether the scene rests, once a second; null when nobody looks. */
    @Volatile var meter: ((Int, Boolean) -> Unit)? = null
    /** The frames a second asked for now, 0 for all of them, and how the slower ones are timed: on the first refresh after most of the wait. */
    @Volatile private var rate = 0; private var shown = false; private var tiltX = 0f; private var tiltY = 0f
    private val beat = object : Choreographer.FrameCallback {
        override fun doFrame(at: Long) { val r = rate; if (r > 0 && shown) { requestRender(); Choreographer.getInstance().postFrameCallbackDelayed(this, 1000L / r - 4) } }
    }

    init {
        isClickable = true
        setEGLContextClientVersion(2)
        setEGLConfigChooser(Smooth())
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = if (still) RENDERMODE_WHEN_DIRTY else RENDERMODE_CONTINUOUSLY
        val signs = Sign.values().map { sign(it) }.toTypedArray()
        change { glyphs = signs }
    }

    /** All changes reach the scene on its own thread. */
    fun change(what: PearlScene.() -> Unit) { queueEvent { scene.what(); if (still) scene.move(1f, true) }; requestRender() }
    fun wake() { change { wake() } }

    /** Draws without a pause, or [next] frames a second, and tells the screen so it can slow down too. Runs on the drawing thread. */
    private fun slow(next: Int) {
        rate = next; renderMode = if (next == 0) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY; ask()
        post { Choreographer.getInstance().removeFrameCallback(beat); if (next > 0) beat.doFrame(0) }
    }
    /** Asks for the fastest rate this screen has, or the slower one in use; Android may still choose another. */
    private fun ask() {
        val best = if (rate > 0) rate.toFloat() else display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 120f
        runCatching { holder.surface.takeIf { it.isValid }?.setFrameRate(best, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
    }

    fun arrange(scale: Float, left: Float, top: Float) {
        queueEvent { if (still || goal == null) { this.scale = scale; this.left = left; this.top = top }; goal = floatArrayOf(scale, left, top) }; requestRender()
    }
    private fun glide(dt: Float) {
        val to = goal ?: return; val ease = min(1f, 0.16f * dt)
        scale += (to[0] - scale) * ease; left += (to[1] - left) * ease; top += (to[2] - top) * ease
    }

    override fun onResume() {
        super.onResume(); shown = true; last = 0; wake()
        if (!still) sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }
    override fun onPause() { shown = false; sensors?.unregisterListener(this); super.onPause() }

    /** Tilting the phone moves the light, as it would over real shell. */
    override fun onSensorChanged(e: SensorEvent) {
        val x = (e.values[0] * -0.16f - 0.2f).coerceIn(-1f, 1f); val y = ((e.values[1] - 7.5f) * 0.14f - 0.4f).coerceIn(-1f, 1f)
        // A hand is never quite still; only a real tilt wakes the scene, and only for a moment.
        val woke = abs(x - tiltX) + abs(y - tiltY) > 0.12f; if (woke) { tiltX = x; tiltY = y }
        queueEvent { if (!scene.touching) { scene.lightToX = x; scene.lightToY = y }; if (woke) scene.wake(1.5f) }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x - left) / scale; val y = (e.y - top) / scale
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(x - PearlScene.CX, y - PearlScene.CY) > 150) return false
                downX = x; downY = y; lastX = x; lastY = y; moved = false; rolled = 0f
                queueEvent { scene.dragging = true }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX; val dy = y - lastY; lastX = x; lastY = y
                if (hypot(x - downX, y - downY) > 8) moved = true
                if (moved) { rolled += hypot(dx, dy); if (rolled > 30) { rolled = 0f; onRoll() } }
                queueEvent { scene.drag(dx, dy) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                queueEvent { scene.dragging = false; scene.touching = false }
                if (e.actionMasked == MotionEvent.ACTION_UP && !moved) performClick()
                return true
            }
        }
        queueEvent { scene.touching = true; scene.touchX = x; scene.touchY = y
            scene.lightToX = (x / PearlScene.W * 2 - 1).coerceIn(-1f, 1f); scene.lightToY = (y / 460 * 2 - 1).coerceIn(-1f, 1f) }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); onCore(); return true }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        fun part(type: Int, text: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, text); GLES20.glCompileShader(it) }
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, part(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 p,q;attribute vec4 c;uniform vec4 m;varying vec2 u;varying vec4 k;void main(){u=q;k=c;gl_Position=vec4(p*m.xy+m.zw,0.,1.);}"))
        // A quad is flat colour, the engraved picture, or a round glow, told apart by its second pair of numbers.
        GLES20.glAttachShader(program, part(GLES20.GL_FRAGMENT_SHADER,
            "precision highp float;varying vec2 u;varying vec4 k;uniform sampler2D t;void main(){if(u.x>5.)gl_FragColor=k;else if(u.x>2.)gl_FragColor=texture2D(t,u-3.)*k;" +
            "else{float r=min(1.,length(u));float f=r<.5?mix(1.,.4,r*2.):mix(.4,0.,r*2.-1.);float d=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5)-.5;gl_FragColor=k*f+vec4(d/255.)*step(.001,f);}}"))
        GLES20.glLinkProgram(program)
        val ok = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) android.util.Log.w("POCOHome", "Shader: " + GLES20.glGetProgramInfoLog(program))
        GLES20.glUseProgram(program); place = GLES20.glGetUniformLocation(program, "m")
        val id = IntArray(1); GLES20.glGenBuffers(1, id, 0); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, scene.data.size * 4, null, GLES20.GL_STREAM_DRAW)
        GLES20.glGenBuffers(1, id, 0); GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, id[0])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, PearlScene.QUADS * 12, index, GLES20.GL_STATIC_DRAW)
        fun input(name: String, size: Int, type: Int, unit: Boolean, at: Int) {
            val l = GLES20.glGetAttribLocation(program, name); GLES20.glEnableVertexAttribArray(l); GLES20.glVertexAttribPointer(l, size, type, unit, 20, at)
        }
        input("p", 2, GLES20.GL_FLOAT, false, 0); input("q", 2, GLES20.GL_FLOAT, false, 8); input("c", 4, GLES20.GL_UNSIGNED_BYTE, true, 16)
        GLES20.glGenTextures(1, id, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
        for ((name, value) in listOf(GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, value)
        ground().let { GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, it, 0); it.recycle() }
        GLES20.glDisable(GLES20.GL_CULL_FACE); GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_DITHER)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glClearColor(4 / 255f, 46 / 255f, 34 / 255f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height); last = 0; ask()
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime(); val gap = if (last == 0L) 8.3f else (now - last) / 1e6f; last = now
        if (still) scene.move(1f, true) else min(2.5f, gap / 16.67f).let { scene.move(it, seconds = gap / 1000); glide(it) }
        scene.draw()
        buffer.clear(); buffer.put(scene.data, 0, scene.used * PearlScene.STRIDE); buffer.flip()
        val w = max(1, width).toFloat(); val h = max(1, height).toFloat()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUniform4f(place, scale * 2 / w, -scale * 2 / h, left * 2 / w - 1, 1 - top * 2 / h)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, scene.used * PearlScene.STRIDE * 4, buffer, GLES20.GL_STREAM_DRAW)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, scene.used * 6, GLES20.GL_UNSIGNED_SHORT, 0)
        if (!still && scene.need != rate) slow(scene.need)
        val watch = meter
        if (watch == null) { frames = 0; since = now; return }
        frames++
        if (now - since > 1_000_000_000L) {
            val fps = Math.round(frames * 1e9f / (now - since)); frames = 0; since = now
            val rests = rate == 30; post { watch(fps, rests) }
        }
    }

    /** The garden of the emerald: the fine veils and needles that every real one carries, and flakes of gold leaf. */
    private fun ground(): Bitmap {
        val wide = PearlScene.W + 60; val s = 2f; val image = Bitmap.createBitmap((wide * s).toInt(), (PearlScene.GROUND_H * s).toInt(), Bitmap.Config.ARGB_8888)
        val g = Canvas(image); val rnd = Seeded(7); val paint = Paint(Paint.ANTI_ALIAS_FLAG); val path = Path(); g.scale(s, s); g.translate(30f, 30f)
        fun ink(r: Int, gr: Int, b: Int, a: Float) = Color.argb((a * 255).toInt(), r, gr, b)
        paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND
        for (k in 0 until 46) {
            var x = rnd.next() * PearlScene.W; var y = rnd.next() * 520; var a = rnd.next() * TAU; path.rewind(); path.moveTo(x, y)
            repeat(9) { a += (rnd.next() - 0.5f) * 1.1f; x += cos(a) * (5 + rnd.next() * 13); y += sin(a) * (5 + rnd.next() * 13); path.lineTo(x, y) }
            paint.color = if (k % 3 != 0) ink(190, 255, 224, 0.025f + rnd.next() * 0.06f) else ink(0, 14, 10, 0.12f + rnd.next() * 0.16f)
            paint.strokeWidth = 0.5f + rnd.next() * rnd.next() * 5; g.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        for (k in 0 until 120) {
            val a = rnd.next() * TAU; val r = 172 + rnd.next() * rnd.next() * 210; val x = PearlScene.CX + cos(a) * r; val y = PearlScene.CY + sin(a) * r * 1.06f; val z = 0.6f + rnd.next() * rnd.next() * 3.6f
            if (y > 452) continue
            val alpha = 0.25f + rnd.next() * 0.6f; val v = GOLD[(rnd.next() * 64).toInt() * 16 + 7 + (rnd.next() * 6).toInt()]
            paint.color = ink(v and 255, v shr 8 and 255, v shr 16 and 255, alpha); path.rewind()
            for (c in 0 until 5) { val b = c / 5f * TAU + rnd.next(); val l = z * (0.5f + rnd.next()); if (c == 0) path.moveTo(x + cos(b) * l, y + sin(b) * l) else path.lineTo(x + cos(b) * l, y + sin(b) * l) }
            path.close(); g.drawPath(path, paint)
        }
        // Nothing touches the two edges: they are drawn out to the sides of a wider window.
        paint.blendMode = android.graphics.BlendMode.CLEAR; for (x in listOf(-31f, PearlScene.W + 26)) g.drawRect(x, -31f, x + 5, 700f, paint); paint.blendMode = null
        paint.color = Color.BLACK
        fun shade(shader: Shader, x: Float, y: Float, r: Float, b: Float) { paint.shader = shader; g.drawRect(x, y, r, b, paint) }
        for (w in Way.values()) shade(RadialGradient(w.x, w.y + 26, 66f, intArrayOf(ink(2, 34, 25, .86f), ink(2, 34, 25, .66f), ink(2, 34, 25, 0f)),
            floatArrayOf(0.1f, 0.6f, 1f), Shader.TileMode.CLAMP), w.x - 66, w.y - 40, w.x + 66, w.y + 92)
        shade(LinearGradient(0f, 356f, 0f, 590f, intArrayOf(ink(4, 46, 34, 0f), ink(4, 46, 34, .78f), ink(4, 46, 34, .97f)), floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP),
            -30f, 356f, wide, PearlScene.GROUND_H)
        shade(LinearGradient(0f, 0f, 0f, 84f, intArrayOf(ink(3, 38, 28, .82f), ink(3, 38, 28, .6f), ink(3, 38, 28, 0f)), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP), -30f, -30f, wide, 84f)
        return image
    }

    /** The dots of one sign, in scene units around the middle, in a random order that never changes. */
    private fun sign(which: Sign): FloatArray {
        val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888); val g = Canvas(image); g.scale(4f, 4f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = if (which == Sign.DEBIAN) 3f else 2.3f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        g.drawPath(PathParser.createPathFromPathData(SIGNS.getValue(which)), paint)
        val dots = ArrayList<Int>(); for (i in 0 until 96 * 96) if (Color.alpha(image.getPixel(i % 96, i / 96)) > 128) dots += i
        image.recycle(); dots.shuffle(kotlin.random.Random(3))
        return FloatArray(dots.size * 2) { i -> val d = dots[i / 2]; ((if (i % 2 == 0) d % 96 else d / 96) - 48) * 2.75f }
    }

    /** Four samples a pixel where the chip offers them, plain otherwise. */
    private class Smooth : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 2, 0)) {
                val want = intArrayOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_RENDERABLE_TYPE, 4,
                    EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE)
                val found = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                if (egl.eglChooseConfig(display, want, found, 1, n) && n[0] > 0) return found[0]!!
            }
            error("No EGL configuration")
        }
    }

    companion object {
        val SIGNS = mapOf(
            Sign.REMOTE to "M7,18a4.5,4.5 0,0 1,-0.6,-8.96 6,6 0,0 1,11.5,1.2A3.9,3.9 0,0 1,17.5,18z",
            Sign.SCREEN to "M8.5,3h7A1.5,1.5 0,0 1,17,4.5v15a1.5,1.5 0,0 1,-1.5,1.5h-7A1.5,1.5 0,0 1,7,19.5v-15A1.5,1.5 0,0 1,8.5,3zM10.8,18.2h2.4",
            Sign.ADB to "M5,4h14v6.5H5zM5,13.5h14V20H5zM8.5,7.25h0.01M8.5,16.75h0.01",
            Sign.DEBIAN to "M4,6l6,6 -6,6M12.5,18.5H20",
            Sign.JOBS to "M12,3l2.4,6.6L21,12l-6.6,2.4L12,21l-2.4,-6.6L3,12l6.6,-2.4z",
            Sign.TOOLS to "M4,4h6v6H4zM14,4h6v6h-6zM4,14h6v6H4zM14,14h6v6h-6z",
            Sign.SETTINGS to "M4,8h10M18,8h2M4,16h2M10,16h10M16,6v4M8,14v4",
            Sign.APPS to "M4.5,4.5h6v6h-6zM4.5,13.5h6v6h-6zM13.5,13.5h6v6h-6zM17,3.5v7M13.8,7.5l3.2,3.2 3.2,-3.2",
            Sign.FILES to "M4,6.5a1.5,1.5 0,0 1,1.5,-1.5H10l2,2.5h6.5A1.5,1.5 0,0 1,20,9v8.5a1.5,1.5 0,0 1,-1.5,1.5h-13A1.5,1.5 0,0 1,4,17.5z")
    }
}
