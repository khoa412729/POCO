package com.mobilemcp.pro

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.gson.JsonObject
import com.mobilemcp.pro.databinding.ActivityMainBinding
import com.mobilemcp.pro.home.Act
import com.mobilemcp.pro.home.GOLD
import com.mobilemcp.pro.home.HomeFeel
import com.mobilemcp.pro.home.HomeState
import com.mobilemcp.pro.home.HomeText
import com.mobilemcp.pro.home.JobLine
import com.mobilemcp.pro.home.Kind
import com.mobilemcp.pro.home.PEARL
import com.mobilemcp.pro.home.PearlScene
import com.mobilemcp.pro.home.Seeded
import com.mobilemcp.pro.home.Shape
import com.mobilemcp.pro.home.TAU
import com.mobilemcp.pro.home.Way
import com.mobilemcp.pro.home.petal
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.service.ConnectionForegroundService
import com.mobilemcp.pro.service.MobileAccessibilityService
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.NativeJobEngine
import com.mobilemcp.pro.service.Readiness
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The home screen: what works now, what the AI is doing, and the few things the owner may want to do about it. */
class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private lateinit var feel: HomeFeel
    private val main = Handler(Looper.getMainLooper())
    private var worker: ScheduledExecutorService? = null
    private val prefs get() = getSharedPreferences("local_pilot", MODE_PRIVATE)

    private var state: HomeState? = null
    private var jobs: List<JobLine> = emptyList()
    private var running: JobLine? = null
    private var focus: Way? = null
    private var picked: String? = null
    private var note: String? = null
    /** The job that just ended, shown whole for a moment before it joins the row below. */
    private var ending: Pair<JobLine, Boolean>? = null
    private var shown: Shape? = null
    private var railKey = ""
    private val widths = HashMap<String, Pair<Float, Int>>()
    private var sheet: BottomSheetDialog? = null
    private fun dp(n: Number) = (n.toFloat() * resources.displayMetrics.density)
    private val ways by lazy { mapOf(Way.REMOTE to ui.remote, Way.SCREEN to ui.screen, Way.ADB to ui.adb, Way.DEBIAN to ui.debian) }
    private val marks by lazy { mapOf(Way.REMOTE to ui.remoteMark, Way.SCREEN to ui.screenMark, Way.ADB to ui.adbMark, Way.DEBIAN to ui.debianMark) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
        // The fastest rate this screen has at its present size.
        display?.let { d -> d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }.maxByOrNull { it.refreshRate } }
            ?.let { best -> window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId } }
        feel = HomeFeel(this)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        touches()
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { _, all -> arrange(all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())); all }
        // Longer words or a larger font take their room from the stone, so the bar below never leaves the screen.
        ui.nav.addOnLayoutChangeListener { _, _, _, _, b, _, _, _, ob -> if (b != ob && b > ui.column.height) ui.root.post { ViewCompat.requestApplyInsets(ui.root) } }
        ui.root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) ui.root.post { ViewCompat.requestApplyInsets(ui.root); widths.clear(); render() } }
        ui.name.fontVariationSettings = "'wght' 700, 'wdth' 125"
        // Opening the app connects. A screen rebuilt after a turn or a theme change leaves things as the owner left them.
        if (savedInstanceState == null && true) connect()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); intent.getStringExtra("mode")?.let { mode = it; if (it == "job") began = 0L }
        if (intent.hasExtra("touch")) ways.getValue(Way.valueOf(intent.getStringExtra("touch")!!)).performClick()
        if (intent.hasExtra("meter")) { ui.name.performClick(); ui.pearl.meter?.let { m -> ui.pearl.meter = { f, w -> m(f, w); android.util.Log.i("POCOHome", "meter $f fps $w ms " + ui.pearl.width + "x" + ui.pearl.height + " rate " + display?.refreshRate) } } } }
    private fun connect() { mode = "ready" }
    private var mode = "ready"; private var began = 0L
    private fun fake(): com.mobilemcp.pro.service.Signals {
        val w = com.mobilemcp.pro.service.Signals(service = "RUNNING", remotePhase = "connected", accessibilityEnabled = true, accessibilityBound = true, adb = true, debianConfigured = true, debian = "ready")
        return when (mode) { "need" -> w.copy(accessibilityEnabled = false, accessibilityBound = false); "off" -> w.copy(service = "STOPPED"); "job" -> w.copy(jobs = 1); "noadb" -> w.copy(adb = false, wifi = false); else -> w }
    }
    private fun fakeJobs(): List<JsonObject> {
        fun o(id: String, st: String, n: Int, t: Int, title: String?, at: Long) = JsonObject().apply { addProperty("job_id", id); addProperty("state", st); addProperty("next_step", n); addProperty("total", t); title?.let { addProperty("title", it); addProperty("sender", "Claude") }; addProperty("updated_ms", at); addProperty("elapsed_ms", 14000) }
        val now = System.currentTimeMillis(); val past = listOf(o("p1", "DONE", 6, 6, "Gửi báo cáo tuần", now - 3600000), o("p2", "CANCELLED", 2, 3, null, now - 7200000), o("p3", "DONE", 2, 2, null, now - 90000000), o("p4", "DONE", 4, 4, null, now - 180000000))
        if (mode == "job" && began == 0L) began = now
        val k = ((now - began) / 4000).toInt(); return if (began == 0L) past else listOf(if (k < 6) o("j1", "RUNNING", k, 6, "Gửi báo cáo", now) else { if (mode == "job") mode = "ready"; o("j1", "DONE", 6, 6, "Gửi báo cáo", began + 24000) }) + past
    }

    /** Scene units are dp on a phone 390 dp wide; a smaller window shrinks the stone, never the words. */
    private fun arrange(bars: androidx.core.graphics.Insets) {
        val w = ui.root.width; val h = ui.root.height; if (w == 0 || h == 0) { ui.root.post { ViewCompat.requestApplyInsets(ui.root) }; return }
        val wide = w > h * 1.1f; val half = if (wide) w / 2 else w
        ui.column.setPadding(if (wide) half else bars.left, bars.top, bars.right, 0); ui.nav.setPadding(0, 0, 0, bars.bottom)
        // On a wide window the stone keeps the left half and the words take the right.
        ui.column.setBackgroundColor(if (wide) 0xE6042E22.toInt() else Color.TRANSPARENT)
        val below = (0 until ui.column.childCount).map { ui.column.getChildAt(it) }.filter { it !== ui.header && it !== ui.stage && (it.layoutParams as LinearLayout.LayoutParams).weight == 0f }
        val words = max(dp(374), below.sumOf { it.height + (it.layoutParams as LinearLayout.LayoutParams).topMargin } - bars.bottom + dp(8))
        val scale = if (wide) min(half / PearlScene.W, (h - bars.top - bars.bottom) / 430f) else min(w / PearlScene.W, max(dp(0.45f), (h - bars.bottom - max(0f, bars.top - dp(14)) - words) / 424f)).coerceAtMost(dp(1.5f))
        val top = if (wide) max(0f, (h - 440 * scale) / 2) else max(0f, bars.top - dp(14)); val left = (half - PearlScene.W * scale) / 2
        ui.stage.layoutParams = ui.stage.layoutParams.apply { height = if (wide) 0 else max(0f, top + 420 * scale - bars.top - dp(48)).toInt() }
        ui.pearl.arrange(scale, left, top)
        for ((way, view) in ways) { view.translationX = left + way.x * scale - dp(44); view.translationY = top + way.y * scale - dp(24) }
        ui.rail.post {
            val at = IntArray(2); ui.rail.getLocationOnScreen(at); val zero = IntArray(2); ui.root.getLocationOnScreen(zero)
            val x = (at[0] - zero[0] + dp(38) - left) / scale - PearlScene.CX; val y = (at[1] - zero[1] + dp(34) - top) / scale - PearlScene.CY
            ui.pearl.change { homeX = x; homeY = y }
        }
    }

    private fun touches() {
        ui.cut.setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.home_power)?.apply { setTint(0xFFCFE6DA.toInt()) }, null, null, null)
        ui.cut.setOnClickListener { feel.play("off"); ui.pearl.change { pulse(3f) }; mode = "off"; clear(); look(200) }
        ui.sound.setOnClickListener { feel.sound = !feel.sound; soundIcon(); main.postDelayed({ feel.play("ring", 1) }, if (feel.sound) 500 else 0) }
        soundIcon()
        // Touching the name shows the frames a second, to check the screen really runs at its full rate.
        ui.name.setOnClickListener {
            if (ui.pearl.meter == null) ui.pearl.meter = { fps, work -> ui.name.text = "$fps khung/giây · ${"%.1f".format(Locale.ROOT, work)} ms" }
            else { ui.pearl.meter = null; ui.name.setText(R.string.app_name) }
        }
        for ((way, view) in ways) view.setOnClickListener {
            if (state?.stopped != false) return@setOnClickListener
            ui.pearl.change { pulse(3f) }; feel.play(if (state?.off(way) == true) "need" else "ring", way.ordinal)
            val same = focus == way; clear(); if (!same) focus = way; render()
        }
        ui.pearl.onRoll = { feel.play("glide") }
        ui.pearl.onCore = {
            ui.pearl.change { pulse(4f) }; feel.play("press")
            if (focus != null || picked != null) { clear(); render() } else if (state?.overall == com.mobilemcp.pro.service.Overall.STOPPED) act(Act.RECONNECT)
        }
        ui.navHome.setOnClickListener { feel.play("tick"); clear(); render() }
        ui.navJobs.setOnClickListener { feel.play("tick"); section("jobs") }
        ui.navTools.setOnClickListener { feel.play("tick"); section("tools") }
        ui.navSettings.setOnClickListener { feel.play("tick"); startActivity(Intent(this, SettingsActivity::class.java)) }
        ui.navHome.isSelected = true
    }
    private fun soundIcon() {
        ui.sound.setImageResource(if (feel.sound) R.drawable.home_sound else R.drawable.home_mute)
        ui.sound.contentDescription = if (feel.sound) "Tắt tiếng" else "Bật tiếng"
    }
    private fun clear() { focus = null; picked = null; note = null }
    private fun section(name: String) = startActivity(Intent(this, OperationsActivity::class.java).putExtra("section", name))

    override fun onStart() {
        super.onStart(); feel.open()
        worker = Executors.newSingleThreadScheduledExecutor().also { it.scheduleWithFixedDelay({ read() }, 0, 700, TimeUnit.MILLISECONDS) }
    }
    override fun onStop() { worker?.shutdownNow(); worker = null; feel.close(); super.onStop() }
    override fun onResume() { super.onResume(); ui.pearl.onResume() }
    override fun onPause() { ui.pearl.onPause(); super.onPause() }
    override fun onDestroy() { main.removeCallbacksAndMessages(null); sheet?.dismiss(); super.onDestroy() }

    private fun look(delay: Long = 0) { worker?.takeIf { !it.isShutdown }?.let { runCatching { it.schedule({ read() }, delay, TimeUnit.MILLISECONDS) } } }
    /** Runs beside the screen: nothing here may hold up a frame, and a slow request does not hold up the next look. */
    private fun aside(what: () -> Unit) { kotlin.concurrent.thread(name = "home-request") { runCatching(what).onFailure { android.util.Log.w("POCOHome", "Request: " + it.javaClass.simpleName) } } }
    private fun read() {
        val now = runCatching { HomeState(Readiness(fake())) }.onFailure { android.util.Log.w("POCOHome", "State: " + it.javaClass.simpleName) }.getOrNull() ?: return
        val list = runCatching { fakeJobs().map { JobLine(it) }.filter { it.state != "UNREADABLE" } }.getOrDefault(emptyList())
        main.post { if (!isFinishing && !isDestroyed) took(now, list) }
    }
    private fun took(now: HomeState, list: List<JobLine>) {
        val before = state; val was = running; val current = list.firstOrNull { it.running }
        state = now; jobs = list; running = current
        if (before != null) {
            val opened = Way.values().filter { before.off(it) && !now.off(it) }; val closed = Way.values().filter { !before.off(it) && now.off(it) }
            if (!now.stopped && !before.stopped) { if (closed.isNotEmpty()) feel.play("need") else if (opened.isNotEmpty() && Way.values().none { now.off(it) }) { feel.play("on"); ui.pearl.change { pulse(5f) } } }
            if (current != null && was == null) { feel.play("press"); ui.pearl.change { pulse(7f); stepSeconds = 0f } }
            if (current != null && was != null && current.id == was.id && current.done > was.done) { feel.play("step", was.done % 6); ui.pearl.change { pulse(2.2f); stepSeconds = 0f } }
            if (was != null && current?.id != was.id) list.firstOrNull { it.id == was.id && !it.running }?.let { end(it) }
        }
        render()
    }
    private fun end(job: JobLine) {
        feel.play(if (job.finished) "done" else "stop"); ui.pearl.change { pulse(if (job.finished) 6f else 2f) }; ending = job to false
        main.postDelayed({ ending = job to true; render() }, 1500); main.postDelayed({ ending = null; render() }, 2300)
    }

    private fun render() {
        val s = state ?: return; val job = picked?.let { id -> jobs.firstOrNull { it.id == id } }; val done = ending; val way = focus
        val text = when {
            s.stopped -> s.home(null, note)
            done != null -> HomeText(if (done.first.finished) "Xong" else "Đã dừng", done.first.result, null)
            way != null -> s.way(way, note)
            job != null -> HomeText(job.title, job.result, Act.STEPS, Act.BACK)
            else -> s.home(running, note)
        }
        headline(text.title); if (ui.sub.text.toString() != text.sub) ui.sub.text = text.sub
        button(ui.first, text.first, true); button(ui.second, text.second, false)
        ui.cut.isVisible = !s.stopped
        for ((w, view) in ways) {
            view.alpha = if (s.stopped) 0.35f else 1f; view.isActivated = s.off(w) && !s.stopped; view.isSelected = way == w && !view.isActivated
            val word = if (s.stopped) "" else s.mark(w); marks.getValue(w).run { if (this.text.toString() != word) this.text = word; isVisible = word.isNotEmpty() }
            (view.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(if (view.isSelected) 0xFF0A2A20.toInt() else if (view.isActivated) 0xFFFFD27A.toInt() else 0xFFFFF6E9.toInt())
            view.contentDescription = HomeState.NAMES.getValue(w) + (if (word.isEmpty()) "" else ", $word")
        }
        fun emblem(j: JobLine, small: Boolean = false) = Shape(Kind.EMBLEM, petals = min(24, j.total), done = min(24, j.done), current = if (j.running) j.done else -1,
            broken = !j.running && !j.finished, small = small)
        val shape = when {
            s.stopped -> Shape(Kind.DUST); done != null -> emblem(done.first, done.second); way != null -> Shape(Kind.GLYPH, way)
            job != null -> emblem(job); running != null -> emblem(running!!); else -> Shape(Kind.SPHERE)
        }
        val closed = BooleanArray(Way.values().size) { s.off(Way.values()[it]) && !s.stopped }; val busy = s.overall == com.mobilemcp.pro.service.Overall.WORKING; shown = shape
        ui.pearl.change { this.shape = shape; closed.copyInto(off); this.busy = busy }
        rail()
    }

    /** The headline stretches or tightens until it fills the line: the font has a width axis. */
    private fun headline(title: String) {
        val room = ui.headline.width; if (ui.headline.text.toString() == title && widths.containsKey(title)) return
        val first = ui.headline.text.isEmpty(); ui.headline.text = title; if (room <= 0) { ui.headline.post { widths.remove(title); headline(title) }; return }
        val (size, wide) = widths.getOrPut(title) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG); paint.typeface = ResourcesCompat.getFont(this, R.font.anybody)
            fun fits(sp: Float, w: Int): Boolean { paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics); paint.fontVariationSettings = "'wght' 750, 'wdth' $w"; return paint.measureText(title) <= room - 2 }
            val sp = listOf(50f, 40f, 32f, 26f).firstOrNull { fits(it, 84) } ?: 26f
            var lo = 50; var hi = 150; while (lo < hi) { val mid = (lo + hi + 1) / 2; if (fits(sp, mid)) lo = mid else hi = mid - 1 }
            sp to lo
        }
        ui.headline.textSize = size; ui.headline.fontVariationSettings = "'wght' 750, 'wdth' $wide"
        if (first || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
        ui.headline.pivotX = 0f; ui.headline.scaleX = 0.55f; ui.headline.alpha = 0.2f
        ui.headline.animate().scaleX(1f).alpha(1f).setDuration(420).setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
    }

    private fun button(view: TextView, act: Act?, main: Boolean) {
        view.isVisible = act != null; if (act == null || view.tag == act) return
        view.tag = act; view.text = act.label; view.setOnClickListener { act(act) }
        if (!main) return
        val colours = when (act) {
            Act.STOP_JOB -> intArrayOf(0xFFB4232E.toInt(), 0xFFB4232E.toInt())
            Act.ACCESSIBILITY, Act.WIRELESS, Act.REMOTE_ON, Act.PAIR, Act.START_DEBIAN -> intArrayOf(0xFFF2BE5C.toInt(), 0xFFF2BE5C.toInt())
            else -> intArrayOf(0xFFFFE3DC.toInt(), 0xFFFFC9D8.toInt(), 0xFFC9C8FF.toInt(), 0xFF96ECDC.toInt(), 0xFFE2F5B4.toInt())
        }
        val face: Drawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colours).apply { cornerRadius = dp(26) }
        view.background = RippleDrawable(ColorStateList.valueOf(0x33000000), face, null); view.setTextColor(if (act == Act.STOP_JOB) Color.WHITE else 0xFF0A2A20.toInt())
    }

    private fun act(act: Act) {
        when (act) {
            Act.RECONNECT -> { feel.play("on"); ui.pearl.change { pulse(5f) }; clear(); connect(); look(300) }
            Act.TERMINAL -> { feel.play("press"); ui.pearl.change { pulse(0f) }; ask("Đang mở Terminal…", "vm_open") { it["terminal_open_message"]?.asString ?: "Chưa mở được Terminal." } }
            Act.START_DEBIAN -> { feel.play("press"); ask("Đang khởi động Debian…", "vm_start") { null } }
            Act.REMOTE_ON -> { feel.play("press"); ask("Đang bật đường từ xa…", "start") { null } }
            Act.UPDATES -> { feel.play("press"); section("apps") }
            Act.PAIR -> { feel.play("press"); section("tools") }
            Act.STOP_JOB -> running?.let { job -> feel.play("press"); aside { NativeJobEngine.get(applicationContext).handle(CommandRequest(null, "job_cancel", NativeCapabilities.objectOf("job_id" to job.id))); read() } }
            Act.STEPS -> (picked?.let { id -> jobs.firstOrNull { it.id == id } } ?: running)?.let { steps(it) }
            Act.ACCESSIBILITY -> { feel.play("press"); startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            Act.WIRELESS -> { feel.play("press"); startActivity(Intent(this, WirelessAdbActivity::class.java)) }
            Act.RECHECK -> focus?.let { check(it) }
            Act.BACK -> { feel.play("press"); ui.pearl.change { pulse(3f) }; clear(); render() }
        }
    }
    /** Sends one request to Debian's side of the app and shows what came of it. */
    private fun ask(waiting: String, action: String, words: (JsonObject) -> String?) {
        note = waiting; render()
        aside {
            val reply = runCatching { NativeCapabilities.get(applicationContext).handle(CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to "computing", "action" to action))) }.getOrNull()
            val said = if (reply?.data == null && reply?.success != true) "Chưa làm được. Mở Công cụ để xem lý do." else runCatching { words(reply.data!!) }.getOrNull()
            main.post { if (note == waiting) { note = said; render(); if (said != null) main.postDelayed({ if (note == said) { note = null; render() } }, 6000) } }
            read()
        }
    }
    private fun check(way: Way) {
        feel.play("ring", way.ordinal); note = "Đang kiểm tra…"; render()
        aside {
            // For ADB a command really goes there and back; the other ways are looked at afresh.
            val fine = if (way != Way.ADB) null else runCatching { NativeCapabilities.get(applicationContext).handle(CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to "embedded_shell_probe"))).data?.get("outcome_verified")?.asBoolean == true }.getOrDefault(false)
            read()
            main.post { if (focus == way) { val ok = fine ?: (state?.off(way) == false); note = "Vừa kiểm tra lúc " + clock("HH:mm").format(Date()) + (if (ok) ", đường này thông." else ", đường này chưa thông."); render() } }
        }
    }

    private fun clock(pattern: String) = SimpleDateFormat(pattern, Locale.ROOT)
    private fun rail() {
        val key = jobs.filter { !it.running }.joinToString { it.id + it.state + it.done } + "|" + picked + "|" + (focus == null && ending == null); if (key == railKey) return
        railKey = key; ui.rail.removeAllViews()
        val day = clock("yyyyMMdd"); val today = day.format(Date())
        item("Bây giờ", null, picked == null && focus == null) { feel.play("press"); ui.pearl.change { pulse(3f) }; clear(); render() }
        for (j in jobs) if (!j.running) {
            val at = Date(j.updated); val time = clock(if (day.format(at) == today) "HH:mm" else "dd/MM").format(at)
            item(time, j, picked == j.id) { feel.play("press"); ui.pearl.change { pulse(3f) }; val same = picked == j.id; clear(); if (!same) picked = j.id; render() }
        }
    }
    private fun item(label: String, job: JobLine?, on: Boolean, pick: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isSelected = on; setPadding(0, dp(4).toInt(), 0, 0); setOnClickListener { pick() }
            contentDescription = if (job == null) label else job.title + ", " + label + ". " + job.result
        }
        box.addView(ImageView(this).apply { setImageBitmap(emblem(job)) }, LinearLayout.LayoutParams(dp(60).toInt(), dp(60).toInt()))
        box.addView(TextView(this).apply { text = label; textSize = 13f; typeface = ResourcesCompat.getFont(context, R.font.be_vietnam_medium); setTextColor(if (on) 0xFFFFF6E9.toInt() else 0xFFA8C9BA.toInt()) })
        box.addView(View(this).apply { background = GradientDrawable().apply { cornerRadius = dp(2); setColor(if (on) 0xFFFFF6E9.toInt() else Color.TRANSPARENT) } }, LinearLayout.LayoutParams(dp(18).toInt(), dp(3).toInt()).apply { topMargin = dp(3).toInt() })
        ui.rail.addView(box, LinearLayout.LayoutParams(dp(76).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    /** A job drawn small: one petal per step, gold where it did not get to. */
    private fun emblem(job: JobLine?): Bitmap {
        val image = Bitmap.createBitmap(dp(60).toInt(), dp(60).toInt(), Bitmap.Config.ARGB_8888); val g = Canvas(image); g.scale(dp(1), dp(1))
        val rnd = Seeded(job?.id?.hashCode() ?: 5); val n = min(24, job?.total ?: 1); val done = min(24, job?.done ?: 1); val e = FloatArray(3); val paint = Paint(Paint.ANTI_ALIAS_FLAG); val path = Path()
        for (i in 0 until 260) {
            petal(i, n, rnd.next(), rnd.next() * 2 - 1, e); if (job == null) e[1] = (e[1] - 0.17f) / 0.83f
            val left = job != null && e[0] >= done; val r = e[1] * 25 * (if (left) 1.04f + rnd.next() * 0.2f else 1f); val x = 30 + cos(e[2]) * r; val y = 30 + sin(e[2]) * r; val s = 1.1f + rnd.next() * 1.3f; val turn = rnd.next() * TAU
            val hue = (((cos(e[2]) * 0.4f + sin(e[2]) * 0.5f + rnd.next() * 0.25f + 3) % 1f) * 64).toInt().coerceIn(0, 63); val v = (if (left) GOLD else PEARL)[hue * 16 + (if (job == null) 8 else 7) + (rnd.next() * 6).toInt()]
            paint.color = Color.rgb(v and 255, v shr 8 and 255, v shr 16 and 255); path.rewind()
            for (j in 0 until 4) { val b = turn + j * TAU / 4 + rnd.next() * 0.4f; if (j == 0) path.moveTo(x + cos(b) * s, y + sin(b) * s) else path.lineTo(x + cos(b) * s, y + sin(b) * s) }
            path.close(); g.drawPath(path, paint)
        }
        return image
    }

    private fun steps(job: JobLine) {
        feel.play("drawer", 1)
        aside {
            val receipt = NativeJobEngine.get(applicationContext).handle(CommandRequest(null, "job_status", NativeCapabilities.objectOf("job_id" to job.id))).data
            val did = receipt?.getAsJsonArray("receipts")?.associate { it.asJsonObject.run { get("step").asInt to (get("action").asString to (get("elapsed_ms")?.asLong ?: 0L)) } }.orEmpty()
            main.post { if (!isFinishing && !isDestroyed) drawer(job, did) }
        }
    }
    private fun drawer(job: JobLine, did: Map<Int, Pair<String, Long>>) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.home_sheet); setPadding(dp(24).toInt(), dp(24).toInt(), dp(24).toInt(), dp(32).toInt()) }
        fun word(value: String, size: Float, font: Int, colour: Int) = TextView(this).apply { text = value; textSize = size; typeface = ResourcesCompat.getFont(context, font); setTextColor(colour) }
        list.addView(word(job.title, 20f, R.font.be_vietnam_semibold, 0xFFFFF6E9.toInt()), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12).toInt() })
        for (i in 0 until job.total) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48).toInt() }; val done = did[i]; val now = done == null && job.running && i == job.done
            row.addView(word("${i + 1}", 14f, R.font.be_vietnam_semibold, if (done != null || now) 0xFF0A2A20.toInt() else 0xFFA8C9BA.toInt()).apply { gravity = Gravity.CENTER
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, if (done != null) intArrayOf(0xFFFFC9D8.toInt(), 0xFFC9C8FF.toInt(), 0xFF96ECDC.toInt()) else if (now) intArrayOf(0xFFF2BE5C.toInt(), 0xFFF2BE5C.toInt()) else intArrayOf(0xFF15543F.toInt(), 0xFF15543F.toInt())).apply { cornerRadius = dp(9) } },
                LinearLayout.LayoutParams(dp(30).toInt(), dp(30).toInt()))
            row.addView(word(done?.first?.let { ACTIONS[it] ?: it } ?: "Bước ${i + 1}", 16f, R.font.be_vietnam_regular, 0xFFFFF6E9.toInt()), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16).toInt() })
            row.addView(word(if (done != null) JobLine.span(done.second) else if (now) "Đang làm" else if (job.running) "Sắp tới" else if (i == job.done) "Dừng ở đây" else "Chưa làm", 14f, R.font.be_vietnam_regular, 0xFFCFE6DA.toInt()))
            list.addView(row)
        }
        sheet?.dismiss()
        sheet = BottomSheetDialog(this).apply {
            setContentView(androidx.core.widget.NestedScrollView(this@MainActivity).apply { addView(list) })
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
            setOnDismissListener { feel.play("drawer", 0) }; show()
        }
    }

    /** Only for a first opening: the local connection needs its token once. */
    private fun askToken() {
        val input = android.widget.EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; hint = "64-character local token" }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Local pilot authentication").setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ ->
                val token = input.text.toString().trim()
                if (!token.matches(Regex("[0-9a-f]{64}"))) { note = "Mã chưa đúng: cần 64 ký tự từ 0 đến 9 và a đến f."; render(); return@setPositiveButton }
                prefs.edit().putString("token", token).apply(); ConnectionForegroundService.open(this)
                runCatching { ContextCompat.startForegroundService(this, Intent(this, ConnectionForegroundService::class.java)
                    .putExtra(ConnectionForegroundService.EXTRA_PORT, 8765).putExtra(ConnectionForegroundService.EXTRA_TOKEN, token)) }.onFailure { note = "Dịch vụ chưa khởi động được."; render() }
            }.create().apply { window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); show() }
    }

    private companion object { val ACTIONS = mapOf("open" to "Mở ứng dụng", "click" to "Chạm", "set_text" to "Gõ chữ", "assert" to "Kiểm tra màn hình") }
}
