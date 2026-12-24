package com.mobilemcp.pro

import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.gson.JsonObject
import com.mobilemcp.pro.home.Failed
import com.mobilemcp.pro.home.rows
import com.mobilemcp.pro.home.word
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.WorkWords
import com.mobilemcp.pro.databinding.ActivityMainBinding
import com.mobilemcp.pro.home.Act
import com.mobilemcp.pro.home.AppsPage
import com.mobilemcp.pro.home.Doing
import com.mobilemcp.pro.home.FilesPage
import com.mobilemcp.pro.home.HomeFeel
import com.mobilemcp.pro.home.HomeState
import com.mobilemcp.pro.home.HomeText
import com.mobilemcp.pro.home.Host
import com.mobilemcp.pro.home.Ink
import com.mobilemcp.pro.home.JobLine
import com.mobilemcp.pro.home.JobsPage
import com.mobilemcp.pro.home.Kind
import com.mobilemcp.pro.home.Kit
import com.mobilemcp.pro.home.Look
import com.mobilemcp.pro.home.Page
import com.mobilemcp.pro.home.Past
import com.mobilemcp.pro.home.PearlScene
import com.mobilemcp.pro.home.Place
import com.mobilemcp.pro.home.Ringing
import com.mobilemcp.pro.home.SettingsPage
import com.mobilemcp.pro.home.Shape
import com.mobilemcp.pro.home.Since
import com.mobilemcp.pro.home.Snapshot
import com.mobilemcp.pro.home.StepsBar
import com.mobilemcp.pro.home.Tone
import com.mobilemcp.pro.home.ToolsPage
import com.mobilemcp.pro.home.Way
import com.mobilemcp.pro.home.Well
import com.mobilemcp.pro.home.WirelessPage
import com.mobilemcp.pro.home.icon
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.service.ConnectionForegroundService
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.NativeJobEngine
import com.mobilemcp.pro.service.Overall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** The app: a home screen that says what is running now, and three more pages over the same stone. */
internal class MainActivity : AppCompatActivity(), Host {
    private lateinit var ui: ActivityMainBinding
    override val screen get() = this
    override val kit by lazy { Kit(this) }
    override val feel by lazy { HomeFeel(this) }
    private val main = Handler(Looper.getMainLooper())
    private var worker: ScheduledExecutorService? = null
    private val prefs get() = getSharedPreferences("local_pilot", MODE_PRIVATE)
    private val app get() = applicationContext

    private var now: Snapshot? = null
    private var place = Place.HOME
    @Volatile private var page: Page? = null
    private var seen: Any? = null
    private var seenAt = 0L
    private var focus: Way? = null
    private var note: String? = null
    /** The job that just ended, shown whole for a moment before it joins the list below. */
    private var ending: Pair<JobLine, Boolean>? = null
    /** The last thing that was at work, so a pause between two commands does not turn the screen over. */
    private var last: Pair<Doing, Long>? = null
    private val keys = HashMap<View, String>()
    private val widths = HashMap<String, Triple<Float, Int, Int>>()
    private var bars = Insets.NONE
    private var sheet: BottomSheetDialog? = null
    private var refill: (() -> Unit)? = null
    private fun dp(n: Number) = n.toFloat() * resources.displayMetrics.density
    private val ways by lazy { mapOf(Way.REMOTE to ui.remote, Way.SCREEN to ui.screen, Way.ADB to ui.adb, Way.DEBIAN to ui.debian) }
    private val marks by lazy { mapOf(Way.REMOTE to ui.remoteMark, Way.SCREEN to ui.screenMark, Way.ADB to ui.adbMark, Way.DEBIAN to ui.debianMark) }
    private val tabs by lazy { mapOf("home" to ui.navHome, "jobs" to ui.navJobs, "tools" to ui.navTools, "settings" to ui.navSettings) }
    private val moves get() = ValueAnimator.areAnimatorsEnabled()

    private val folders = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data; val uri = data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            say(if (runCatching { NativeCapabilities.rememberTree(this, uri, data.flags) }.isSuccess) "Đã chọn thư mục chung." else "Android không cho dùng thư mục này. Chọn thư mục khác."); reread()
        }
    }
    private var picked: ((android.net.Uri) -> Unit)? = null
    private fun took(uri: android.net.Uri?) { val then = picked; picked = null; if (uri != null) then?.invoke(uri) ?: say("Màn hình vừa mở lại nên chưa nhận được. Chọn lại lần nữa nhé.") }
    private val photos = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { took(it) }
    private val papers = registerForActivityResult(ActivityResultContracts.OpenDocument()) { took(it) }
    override fun pick(photo: Boolean, then: (android.net.Uri) -> Unit) {
        picked = then
        if (photo) photos.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else papers.launch(arrayOf("*/*"))
    }
    /** A picture shared from another app. Reading it needs no way in, so one the owner cut stays cut. */
    private fun shared(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND) return false
        val picture = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java) ?: return true
        sheet?.dismiss(); go(Place.FILES); (page as? FilesPage)?.words(picture); return true
    }
    private val back = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() = go(if (place.inner) Place.TOOLS else Place.HOME) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
        // The fastest rate this screen has at its present size.
        display?.let { d -> d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }.maxByOrNull { it.refreshRate } }
            ?.let { best -> window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId } }
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ui.panel.background = kit.shape(0xF50A3C2D.toInt(), 24, Ink.LINE)
        // Large text: names in the fixed places round the screen grow a fifth at most, so none is cut or runs into its neighbour. Everything read grows in full.
        fun hold(v: View, most: Float) { if (v is ViewGroup) for (i in 0 until v.childCount) hold(v.getChildAt(i), most) else if (v is TextView) { v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, v.textSize * min(1f, most / resources.configuration.fontScale)); v.maxLines = 1 } }
        for (v in listOf(ui.header, ui.nav)) hold(v, 1.2f)
        for (v in listOf(ui.remote, ui.screen, ui.adb, ui.debian)) { hold(v, 1.1f); v.isVisible = false } // Shown once they have their places.
        touches()
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { _, all ->
            bars = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keys = all.getInsets(WindowInsetsCompat.Type.ime()).bottom
            // Typing: the bar steps aside and the field stays above the keyboard.
            ui.column.setPadding(bars.left, bars.top, bars.right, keys); ui.nav.isVisible = keys == 0; ui.nav.setPadding(0, 0, 0, bars.bottom); ui.root.post { arrange() }; all
        }
        // The words come first; the stone lives in the room they leave.
        for (v in listOf(ui.root, ui.stage, ui.panel, ui.pageHead)) v.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot || t != ot) ui.root.post { recents(); arrange() } }
        ui.headline.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) ui.headline.post { ui.headline.text.toString().takeIf { it.isNotEmpty() }?.let { headline(it) } } }
        for (v in listOf(ui.name, ui.pageTitle)) v.fontVariationSettings = "'wght' 700"
        onBackPressedDispatcher.addCallback(this, back)
        go(Place.of(savedInstanceState?.getString("page") ?: intent.getStringExtra("page")), first = true)
        // Opening the app connects. A screen rebuilt after a turn or a theme change leaves things as the owner left them.
        if (savedInstanceState == null && !shared(intent) && ConnectionForegroundService.state != "SHUTTING_DOWN") connect()
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("page", place.name) }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); if (shared(intent)) return
        intent.getStringExtra("page")?.let { if (!prefs.getString("token", null).isNullOrEmpty()) sheet?.dismiss(); go(Place.of(it)) }
        if (ConnectionForegroundService.state == "STOPPED") connect()
    }
    private fun connect() { ConnectionForegroundService.open(this); if (prefs.getString("token", null).isNullOrEmpty()) askToken() }

    /** Scene units are dp on a phone 390 dp wide; a smaller room shrinks the stone, never the words. */
    private fun arrange() {
        val w = ui.root.width; val h = ui.root.height; if (w == 0 || h == 0) return
        val wide = w > h * 1.1f; val half = if (wide) w / 2 else w; val side = if (wide) half else 0
        // On a wide window the stone keeps the left half and the words take the right.
        if (ui.home.paddingLeft != side) { ui.home.setPadding(side, 0, 0, 0); return }
        val top = max(0f, bars.top - dp(14)); val floor = if (wide) ui.nav.top.toFloat() else (ui.header.bottom + ui.stage.height).toFloat()
        if (ui.home.isVisible || scale == 0f) {
            scale = min(half / PearlScene.W, (floor - top - dp(82)) / 354f).coerceIn(dp(0.42f), dp(1.5f)); left = (half - PearlScene.W * scale) / 2; above = top
            ui.pearl.arrange(scale, left, top)
            for ((way, view) in ways) {
                val x = left + way.x * scale - dp(52); val y = top + way.y * scale - dp(24)
                if (moves && view.isVisible && view.translationX != 0f) view.animate().translationX(x).translationY(y).setDuration(300).start() else { view.translationX = x; view.translationY = y }
                view.isVisible = ui.home.isVisible && ui.panel.height > 0 // Before the first look at the state their place is not known.
            }
        }
        val signX = (w - bars.right - dp(60) - left) / scale - PearlScene.CX; val signY = (ui.header.bottom + dp(40) - above) / scale - PearlScene.CY; val signSize = dp(0.36f) / scale
        val row = ui.recent.takeIf { it.isVisible && it.height > 0 }; val homeY = ((row?.let { ui.header.bottom + it.top + dp(70) } ?: floor) - above) / scale - PearlScene.CY; val homeX = (side + dp(48) - left) / scale - PearlScene.CX
        ui.pearl.change { this.signX = signX; this.signY = signY; this.signSize = signSize; this.homeX = homeX; this.homeY = homeY }
    }
    private var scale = 0f; private var left = 0f; private var above = 0f

    private fun touches() {
        ui.cut.setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.home_power)?.apply { setTint(Ink.SOFT) }, null, null, null)
        ui.cut.setOnClickListener { feel.play("off"); ui.pearl.change { pulse(3f) }; ConnectionForegroundService.manualStop(this); clear(); look(200) }
        ui.sound.setOnClickListener { sounds() }; soundIcon()
        ui.back.setOnClickListener { feel.play("press"); go(Place.TOOLS) }
        // Touching the name shows the frames a second, to check the screen really runs at its full rate.
        ui.name.setOnClickListener {
            if (ui.pearl.meter == null) ui.pearl.meter = { fps, rests -> ui.name.text = "$fps hình/giây" + if (rests) " · nghỉ" else "" }
            else { ui.pearl.meter = null; name() }
        }
        for ((way, view) in ways) view.setOnClickListener {
            if (now?.state?.stopped != false) return@setOnClickListener
            ui.pearl.change { pulse(3f) }; feel.play(if (now?.state?.off(way) == true) "need" else "ring", way.ordinal)
            val same = focus == way; clear(); if (!same) focus = way; render()
        }
        ui.pearl.onRoll = { feel.play("glide") }
        ui.pearl.onCore = { if (place == Place.HOME) {
            ui.pearl.change { pulse(4f) }; feel.play("press")
            if (focus != null) { clear(); render() } else if (now?.state?.overall == Overall.STOPPED) act(Act.RECONNECT)
        } }
        for ((name, view) in tabs) view.setOnClickListener { feel.play("tick"); clear(); go(Place.of(name)) }
        ui.strip.setOnClickListener { feel.play("press"); go(Place.JOBS) }
        ui.strip.contentDescription = "Đang chạy"
    }
    private fun name() { if (ui.pearl.meter == null) ui.name.text = if (place.inner) "Công cụ" else getString(R.string.app_name) }
    private fun soundIcon() {
        ui.sound.setImageResource(if (feel.sound) R.drawable.home_sound else R.drawable.home_mute)
        ui.sound.contentDescription = "Chọn âm thanh. " + if (feel.sound) "Đang dùng ${feel.tone.label}, ${feel.ringing.label.lowercase()}" else "Đang tắt tiếng"
    }
    private fun clear() { focus = null; note = null }

    // The pages.
    override fun go(to: Place) = go(to, first = false)
    private fun go(to: Place, first: Boolean) {
        if (to == place && !first) { if (to == Place.HOME) render() else ui.scroll.smoothScrollTo(0, 0); return }
        place = to; seen = null; seenAt = 0
        page = when (to) {
            Place.HOME -> null; Place.JOBS -> JobsPage(this); Place.TOOLS -> ToolsPage(this); Place.SETTINGS -> SettingsPage(this)
            Place.WIRELESS -> WirelessPage(this); Place.APPS -> AppsPage(this); Place.FILES -> FilesPage(this)
        }
        val home = to == Place.HOME; back.isEnabled = !home
        ui.home.isVisible = home; ui.page.isVisible = !home; ui.sound.isVisible = home; ui.back.isVisible = to.inner; ways.values.forEach { it.isVisible = home && scale != 0f }
        // On a page the words stand on a dark side, and its sign keeps the bright one.
        for (v in listOf(ui.header, ui.pageHead)) v.background = if (home) null else android.graphics.drawable.GradientDrawable().apply {
            orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT; setColors(intArrayOf(0xE6042A1F.toInt(), 0xD9042A1F.toInt(), 0x00042A1F, 0x00042A1F), floatArrayOf(0f, 0.5f, 0.76f, 1f))
        }
        ui.pearl.importantForAccessibility = if (home) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        for ((name, view) in tabs) { val on = name == to.tab; view.isSelected = on; view.alpha = if (on) 1f else 0.75f; view.setTextColor(if (on) Ink.LIGHT else Ink.SOFT) }
        name(); say(null); ui.pageBody.removeAllViews()
        page?.let { p ->
            title(p.title); ui.pageBody.addView(p.body); ui.scroll.scrollTo(0, 0)
            if (moves && !first) { ui.scroll.translationY = dp(24); ui.scroll.alpha = 0.3f; ui.scroll.animate().translationY(0f).alpha(1f).setDuration(200).start() }
        }
        render(); reread(); ui.root.post { arrange() }
    }

    /** One line, as large as the room beside the page's sign lets it be. */
    private fun title(words: String) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ResourcesCompat.getFont(this@MainActivity, R.font.noto_serif_display); fontVariationSettings = "'wght' 650" }
        val room = resources.displayMetrics.widthPixels - dp(138)
        val size = listOf(38f, 34f, 30f, 26f, 22f).firstOrNull { paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, it, resources.displayMetrics); paint.measureText(words) <= room } ?: 22f
        ui.pageTitle.text = words; ui.pageTitle.textSize = size; ui.pageTitle.fontVariationSettings = "'wght' 650"
    }

    override fun onStart() {
        super.onStart(); feel.open()
        worker = Executors.newSingleThreadScheduledExecutor().also { it.scheduleWithFixedDelay({ read() }, 0, 700, TimeUnit.MILLISECONDS) }
    }
    override fun onStop() { worker?.shutdownNow(); worker = null; feel.close(); super.onStop() }
    override fun onResume() { super.onResume(); ui.pearl.onResume(); reread() }
    override fun onPause() { ui.pearl.onPause(); super.onPause() }
    override fun onUserInteraction() { super.onUserInteraction(); if (place == Place.HOME) ui.pearl.wake() }
    override fun onDestroy() { main.removeCallbacksAndMessages(null); sheet?.dismiss(); super.onDestroy() }

    override fun reread() { seenAt = 0; look() }
    private fun look(delay: Long = 0) { worker?.takeIf { !it.isShutdown }?.let { runCatching { it.schedule({ read() }, delay, TimeUnit.MILLISECONDS) } } }
    /** Runs beside the screen: nothing here may hold up a frame, and a slow request does not hold up the next look. */
    private fun aside(what: () -> Unit) { kotlin.concurrent.thread(name = "home-request") { runCatching(what).onFailure { android.util.Log.w("POCOHome", "Request: " + it.javaClass.simpleName) } } }
    private fun read() {
        val shot = runCatching { Snapshot.read(app) }.onFailure { android.util.Log.w("POCOHome", "State: " + it.javaClass.simpleName) }.getOrNull() ?: return
        val p = page; val at = android.os.SystemClock.elapsedRealtime(); val fresh = p != null && at - seenAt >= p.every
        val extra = if (fresh) runCatching { p!!.read(app) }.onFailure { android.util.Log.w("POCOHome", "Page: " + it.javaClass.simpleName) }.getOrNull() else null
        main.post { if (!isFinishing && !isDestroyed) { if (fresh && p === page) { seen = extra; seenAt = at }; took(shot) } }
    }
    private fun took(shot: Snapshot) {
        val before = now; now = shot
        val a = before?.state; val b = shot.state; val was = before?.jobs?.firstOrNull { it.running }; val job = shot.jobs.firstOrNull { it.running }
        if (a != null) {
            val opened = Way.values().filter { a.off(it) && !b.off(it) }; val closed = Way.values().filter { !a.off(it) && b.off(it) }
            if (!b.stopped && !a.stopped) { if (closed.isNotEmpty()) feel.play("need") else if (opened.isNotEmpty() && Way.values().none { b.off(it) }) { feel.play("on"); ui.pearl.change { pulse(5f) } } }
            if (job != null && was == null) { feel.play("press"); ui.pearl.change { pulse(7f); stepSeconds = 0f } }
            if (job != null && was != null && job.id == was.id && job.done > was.done) { feel.play("step", was.done % 6); ui.pearl.change { pulse(2.2f); stepSeconds = 0f } }
            if (was != null && job?.id != was.id) shot.jobs.firstOrNull { it.id == was.id && !it.running }?.let { end(it) }
        }
        shot.doing.firstOrNull()?.let { last = it to System.currentTimeMillis() }
        render(); refill?.invoke()
    }
    private fun end(job: JobLine) {
        feel.play(if (job.finished) "done" else "stop"); ui.pearl.change { pulse(if (job.finished) 6f else 2f) }; ending = job to false
        main.postDelayed({ ending = job to true; render() }, 1500); main.postDelayed({ ending = null; last = null; render() }, 2300)
    }

    private fun render() {
        // Until the phone has been read once there is nothing true to say.
        strip(); val shot = now; ui.panel.isVisible = shot != null; if (shot == null) return; val s = shot.state
        ui.cut.isVisible = !s.stopped && place == Place.HOME
        page?.let { p -> val line = p.line(shot); if (ui.pageLine.text.toString() != line) ui.pageLine.text = line; p.show(shot, seen) }
        val done = ending; val way = focus; val first = shot.doing.firstOrNull(); val pause = last?.takeIf { first == null && System.currentTimeMillis() - it.second < 12_000 && it.first.job == null }?.first
        val text = when {
            s.stopped -> s.home(note = note)
            done != null -> HomeText(if (done.first.finished) "Xong" else "Đã dừng", done.first.title + ". " + done.first.result, null)
            way != null -> s.way(way, note)
            first == null && pause != null && note == null -> HomeText(pause.title, pause.about, Act.WORK)
            else -> s.home(shot.doing, note)
        }
        val busy = way == null && done == null && !s.stopped && first != null; val paused = way == null && done == null && !s.stopped && first == null && pause != null && note == null
        val failed = paused && shot.past.firstOrNull { it.title == pause!!.title }?.fine == false
        kicker(if (busy) first else null, paused, failed, way == null && done == null && !s.stopped); headline(text.title)
        if (ui.sub.text.toString() != text.sub) ui.sub.text = text.sub
        ui.sub.isVisible = text.sub.isNotEmpty()
        val job = if (busy) first!!.job else null; ui.progress.isVisible = job != null
        if (job != null) (ui.progress.getChildAt(0) as? StepsBar ?: StepsBar(this).also { ui.progress.addView(it, FrameLayout.LayoutParams(-1, -2)) }).show(job.total, job.done, true)
        others(if (busy) shot.doing.drop(1) else emptyList())
        button(ui.first, text.first, true); button(ui.second, text.second, false); ui.buttons.isVisible = text.first != null
        for ((w, view) in ways) {
            view.alpha = if (s.stopped) 0.45f else 1f; view.isActivated = s.off(w) && !s.stopped; view.isSelected = way == w && !view.isActivated
            val word = s.word(w, shot.used(w)); val used = shot.used(w) && !view.isActivated
            marks.getValue(w).run { if (this.text.toString() != word) this.text = word; setTextColor(if (view.isActivated) Ink.GOLD else if (used) Ink.LIGHT else Ink.SOFT); typeface = kit.font(if (used || view.isActivated) kit.bold else kit.regular) }
            (view.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(if (view.isSelected) Ink.DARK else if (view.isActivated) Ink.GOLD else Ink.LIGHT)
            view.contentDescription = HomeState.NAMES.getValue(w) + ", " + word
        }
        recents()
        fun emblem(j: JobLine, small: Boolean = false) = Shape(Kind.EMBLEM, petals = min(24, j.total), done = min(24, j.done), current = if (j.running) j.done else -1, broken = !j.running && !j.finished, small = small)
        val sign = place.sign; val at = first ?: pause
        val shape = when {
            sign != null -> Shape(Kind.GLYPH, page = sign); s.stopped -> Shape(Kind.DUST); done != null -> emblem(done.first, done.second); way != null -> Shape(Kind.GLYPH, way)
            first?.job != null -> emblem(first.job); else -> at?.way?.let { Shape(Kind.GLYPH, it) } ?: Shape(Kind.SPHERE)
        }
        val closed = BooleanArray(Way.values().size) { s.off(Way.values()[it]) && !s.stopped }; val used = BooleanArray(Way.values().size) { shot.used(Way.values()[it]) }
        ui.pearl.change { this.shape = shape; ways(closed, used) }
    }

    /** Builds a group again only when what it shows has changed. */
    private fun fresh(group: ViewGroup, key: String): Boolean { if (keys[group] == key) return false; keys[group] = key; group.removeAllViews(); return true }
    /** Above the headline, always in the same place: what runs now and for how long, that it just ended, or that nothing runs. */
    private fun kicker(doing: Doing?, paused: Boolean, failed: Boolean, shown: Boolean) {
        ui.kicker.isVisible = shown
        if (!fresh(ui.kicker, if (doing != null) "run|${doing.where}|${doing.since}" else "$paused|$failed|$shown")) return
        if (doing != null) {
            ui.kicker.addView(Well(this, doing.where.icon, Look.RUN), LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(10) })
            ui.kicker.addView(kit.word("Đang chạy", 16f, kit.bold, Ink.GOLD), LinearLayout.LayoutParams(0, -2, 1f))
            ui.kicker.addView(since(doing.since, 16f))
        } else if (shown) {
            ui.kicker.addView(kit.sign(if (failed) R.drawable.ic_cross else if (paused) R.drawable.ic_check else R.drawable.home_nav_jobs, if (failed) Ink.GOLD else Ink.SOFT, 22), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)).apply { marginEnd = kit.dp(10) })
            ui.kicker.addView(kit.word(if (failed) "Vừa chạy, không xong" else if (paused) "Vừa xong, chờ lệnh tiếp theo" else "Không có gì đang chạy", 16f, kit.medium, if (failed) Ink.GOLD else Ink.SOFT))
        }
    }
    private fun since(at: Long, size: Float) = Since(this, at).apply { textSize = size; typeface = kit.font(kit.bold); setTextColor(Ink.LIGHT); fontFeatureSettings = "tnum" }
    /** What else runs at the same time: two lines, and how many more there are. */
    private fun others(list: List<Doing>) {
        ui.others.isVisible = list.isNotEmpty(); if (!fresh(ui.others, list.joinToString { it.title + it.since }.ifEmpty { "-" }) || list.isEmpty()) return
        ui.others.addView(View(this).apply { setBackgroundColor(Ink.LINE) }, LinearLayout.LayoutParams(-1, kit.dp(1)).apply { topMargin = kit.dp(12); bottomMargin = kit.dp(4) })
        for (d in list.take(2)) ui.others.addView(line(d), LinearLayout.LayoutParams(-1, -2))
        if (list.size > 2) ui.others.addView(kit.word("và ${list.size - 2} tiến trình nữa", 15f, kit.regular, Ink.SOFT).apply { setPadding(kit.dp(38), 0, 0, 0) })
    }
    private fun line(d: Doing) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(40)
        addView(Well(context, d.where.icon, Look.RUN), LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(10) })
        addView(kit.word(d.title, 15.5f, kit.medium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)); addView(since(d.since, 15f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(10) })
    }
    /** On the other pages one line at the foot keeps saying what is running. */
    private fun strip() {
        val shot = now; val first = shot?.doing?.firstOrNull()?.takeIf { place != Place.HOME && place != Place.JOBS }
        ui.strip.isVisible = first != null; ui.navJobs.text = if (shot != null && shot.doing.isNotEmpty()) "Tiến trình · ${shot.doing.size}" else "Tiến trình"
        if (!fresh(ui.strip, first?.let { shot.line + it.since + it.about } ?: "-") || first == null) return
        ui.strip.addView(Well(this, first.where.icon, Look.RUN), LinearLayout.LayoutParams(kit.dp(32), kit.dp(32)).apply { marginEnd = kit.dp(12) })
        ui.strip.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            for ((words, size, face) in listOf(Triple("Đang chạy: " + first.title, 15.5f, kit.bold), Triple(if (shot.doing.size > 1) "và ${shot.doing.size - 1} tiến trình nữa" else first.about, 13.5f, kit.regular)))
                addView(kit.word(words, size, face, if (face == kit.bold) Ink.LIGHT else Ink.SOFT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        ui.strip.addView(since(first.since, 15f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(10) })
    }
    /** The last few things that ended, as many as leave the stone its room. */
    private fun recents() {
        val shot = now ?: return; val wide = ui.root.width > ui.root.height * 1.1f; val text = resources.configuration.fontScale.coerceAtLeast(1f)
        val room = (ui.home.height - ui.panel.height) / resources.displayMetrics.density - (if (wide) 20 else 320) - 44 * text
        val rows = if (focus != null || ui.home.height == 0) 0 else min(shot.past.size, (room / (62 * text)).toInt().coerceIn(0, 3)); val list = shot.past.take(rows)
        ui.recent.isVisible = rows > 0; if (!fresh(ui.recent, list.joinToString { it.title + it.result + Past.ago(it.at) }.ifEmpty { "-" }) || rows == 0) return
        ui.recent.addView(kit.section("Vừa xong", kit.link("Xem tất cả") { feel.play("press"); go(Place.JOBS) }).apply { setPadding(kit.dp(6), 0, kit.dp(4), 0) })
        ui.recent.addView(kit.plate().apply { for (p in list) addView(past(p), LinearLayout.LayoutParams(-1, -2)) })
    }
    private fun past(p: Past) = kit.row(if (p.job == null) p.where.icon else null, p.title, p.result, if (p.fine) Look.PLAIN else Look.WAIT, kit.word(Past.ago(p.at), 14f, kit.regular, Ink.DIM),
        p.job?.let { kit.emblemView(it) }) { feel.play("press"); if (p.job != null) steps(p.job) else go(Place.JOBS) }

    /** The headline stretches or tightens until it fills the line: the font has a width axis. A long one takes two lines instead of shrinking. */
    private fun headline(title: String) {
        val room = ui.headline.width; val same = ui.headline.text.toString() == title; val key = "$title|$room"; if (same && keys[ui.headline] == key) return
        val first = ui.headline.text.isEmpty(); ui.headline.text = title; if (room <= 0) return
        keys[ui.headline] = key
        val (size, wide, lines) = widths.getOrPut(key) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG); paint.typeface = ResourcesCompat.getFont(this, R.font.noto_serif_display)
            fun fits(sp: Float, w: Int): Boolean { paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics); paint.fontVariationSettings = "'wght' 650, 'wdth' $w"; return paint.measureText(title) <= room - 2 }
            val sp = listOf(50f, 44f, 38f, 33f).firstOrNull { fits(it, 80) } ?: return@getOrPut Triple(30f, 88, 2)
            var lo = 80; var hi = 100; while (lo < hi) { val mid = (lo + hi + 1) / 2; if (fits(sp, mid)) lo = mid else hi = mid - 1 }
            Triple(sp, lo, 1)
        }
        ui.headline.textSize = size; ui.headline.maxLines = lines; ui.headline.fontVariationSettings = "'wght' 650, 'wdth' $wide"
        if (first || same || !moves) return
        ui.headline.pivotX = 0f; ui.headline.scaleX = 0.7f; ui.headline.alpha = 0.2f
        ui.headline.animate().scaleX(1f).alpha(1f).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }
    private fun button(view: TextView, act: Act?, main: Boolean) {
        view.isVisible = act != null; if (act == null || view.tag == act) return
        view.tag = act; view.text = act.label; view.setOnClickListener { act(act) }
        val need = act in setOf(Act.ACCESSIBILITY, Act.WIRELESS, Act.REMOTE_ON, Act.PAIR, Act.START_DEBIAN)
        view.background = kit.touch(if (act == Act.STOP_JOB) kit.shape(Ink.RUBY, 26) else if (!main) kit.shape(Ink.RAISED, 26, 0xFF2C7D61.toInt()) else if (need) kit.shape(0xFFF2BE5C.toInt(), 26) else kit.sheen(Ink.SHEEN, 26), main)
        view.setTextColor(if (act == Act.STOP_JOB) Color.WHITE else if (main) Ink.DARK else Ink.LIGHT)
    }

    override fun act(act: Act) {
        when (act) {
            Act.RECONNECT -> { feel.play("on"); ui.pearl.change { pulse(5f) }; clear(); connect(); look(300) }
            Act.TERMINAL -> { feel.play("press"); ui.pearl.change { pulse(0f) }; ask("Đang mở Terminal…", "vm_open") { it["terminal_open_message"]?.asString } }
            Act.START_DEBIAN -> { feel.play("press"); ask("Đang khởi động Debian…", "vm_start") { null } }
            Act.REMOTE_ON -> { feel.play("press"); ask("Đang bật đường từ xa…", "start") { null } }
            Act.UPDATES -> { feel.play("press"); go(Place.APPS) }
            Act.PAIR -> { feel.play("press"); go(Place.TOOLS) }
            Act.WORK -> { feel.play("press"); go(Place.JOBS) }
            Act.STOP_JOB -> now?.doing?.firstOrNull { it.job != null }?.job?.let { stop(it) }
            Act.STEPS -> now?.doing?.firstOrNull { it.job != null }?.job?.let { steps(it) }
            Act.ACCESSIBILITY -> { feel.play("press"); startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            Act.WIRELESS -> { feel.play("press"); go(Place.WIRELESS) }
            Act.RECHECK -> focus?.let { check(it) }
            Act.BACK -> { feel.play("press"); ui.pearl.change { pulse(3f) }; clear(); render() }
        }
    }
    override fun stop(job: JobLine) { feel.play("press"); say("Đang dừng: " + job.title); aside { NativeJobEngine.get(app).handle(CommandRequest(null, "job_cancel", NativeCapabilities.objectOf("job_id" to job.id))); read() } }
    /** What was answered shows on the home panel, or at the foot of any other page. */
    private fun tell(words: String?, over: String? = null) {
        if (place != Place.HOME) { say(words, lasting = over == null && words?.endsWith("…") == true); return }
        if (over != null && note != over) return
        note = words; render(); if (words != null && over != null) main.postDelayed({ if (note == words) { note = null; render() } }, 6000)
    }
    /** Sends one request to Debian's side of the app and shows what came of it. */
    private fun ask(waiting: String, action: String, words: (JsonObject) -> String?) {
        tell(waiting)
        aside {
            val reply = runCatching { Page.ask(app, CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to "computing", "action" to action))) }.getOrNull()
            val told = reply?.data?.let { d -> runCatching { words(d) }.getOrNull() } ?: if (reply?.success == false) Failed.words(reply.code, reply.data?.word("cause").orEmpty() + " " + reply.error.orEmpty()) else null
            main.post { if (!isDestroyed) tell(told, waiting) }; read()
        }
    }
    private fun check(way: Way) {
        feel.play("ring", way.ordinal); note = "Đang kiểm tra…"; render()
        aside {
            // For ADB a command really goes there and back; the other ways are looked at afresh.
            val fine = if (way != Way.ADB) null else runCatching { Page.ask(app, CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to "embedded_shell_probe"))).data?.get("outcome_verified")?.asBoolean == true }.getOrDefault(false)
            read()
            main.post { if (focus == way) { val ok = fine ?: (now?.state?.off(way) == false); note = "Vừa kiểm tra lúc " + SimpleDateFormat("HH:mm", Locale.ROOT).format(Date()) + (if (ok) ", đường này thông." else ", đường này chưa thông."); render() } }
        }
    }
    override fun <T> run(waiting: String, work: () -> T, show: (T) -> Unit) {
        say(waiting, lasting = true)
        aside {
            val result = runCatching(work)
            main.post { if (!isFinishing && !isDestroyed) { if (ui.said.text.toString() == waiting) say(null); result.onSuccess(show).onFailure { feel.play("need"); say(Page.reason(it)) }; reread() } }
        }
    }
    private var saying = 0
    override fun say(message: String?, lasting: Boolean) {
        val mine = ++saying; ui.said.isVisible = message != null; if (message == null) return
        ui.said.text = message; if (!lasting) main.postDelayed({ if (saying == mine) ui.said.isVisible = false }, 7000)
    }
    override fun folder() = folders.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))

    // Sheets.
    override fun close() { sheet?.dismiss() }
    override fun sheet(title: String, about: String?, build: LinearLayout.() -> Unit) = slide(panel(title, about).apply(build))
    private fun panel(title: String, about: String? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(kit.dp(20), kit.dp(10), kit.dp(20), kit.dp(32))
        addView(View(context).apply { background = kit.shape(0x66FFF6E9, 2) }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = kit.dp(12) })
        addView(kit.word(title, 26f, R.font.noto_serif_display).apply { fontVariationSettings = "'wght' 650"; includeFontPadding = false; ViewCompat.setAccessibilityHeading(this, true) })
        if (about != null) addView(kit.word(about, 15.5f, kit.regular, Ink.SOFT).apply { setPadding(0, kit.dp(4), 0, 0); setLineSpacing(dp(2), 1f) })
        addView(kit.gap(16))
    }
    private fun slide(list: View, secret: Boolean = false, closed: () -> Unit = {}) {
        sheet?.dismiss(); feel.play("drawer", 1)
        sheet = BottomSheetDialog(this).apply {
            if (secret) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            setContentView(androidx.core.widget.NestedScrollView(this@MainActivity).apply { addView(list); setBackgroundResource(R.drawable.home_sheet); clipToOutline = true })
            behavior.maxHeight = (ui.root.height * 0.86f).toInt().coerceAtLeast(kit.dp(280)) // The page stays in sight above a long sheet, to tap on and close it.
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
            behavior.skipCollapsed = true; behavior.state = BottomSheetBehavior.STATE_EXPANDED
            setOnDismissListener { if (sheet === this) { sheet = null; refill = null }; closed(); feel.play("drawer", 0) }; show()
        }
    }

    /** The steps of one job. While it runs the sheet keeps up with it. */
    override fun steps(job: JobLine) {
        aside {
            val did = did(job)
            main.post { if (!isFinishing && !isDestroyed) {
                val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; stepRows(list, job, did)
                slide(panel(job.title, listOfNotNull(job.sender?.let { "$it gửi" }, job.app?.let { "trong $it" }, "lúc " + SimpleDateFormat("HH:mm, dd/MM", Locale.ROOT).format(Date(job.created))).joinToString(" · ").replaceFirstChar(Char::uppercase)).apply { addView(list) })
                var shown = job
                refill = { now?.jobs?.firstOrNull { it.id == job.id }?.takeIf { it.done != shown.done || it.state != shown.state || it.action != shown.action }?.let { next -> shown = next; aside { val more = did(next); main.post { if (!isDestroyed) stepRows(list, next, more) } } } }
            } }
        }
    }
    /** What each step of a job is, and how long the finished ones took. */
    private class Did(val names: List<String?>, val took: Map<Int, Long>)
    private fun did(job: JobLine): Did {
        val r = NativeJobEngine.get(app).handle(CommandRequest(null, "job_status", NativeCapabilities.objectOf("job_id" to job.id))).data
        val done = r?.rows("receipts").orEmpty().associateBy { it["step"].asInt }; val plan = r?.rows("plan").orEmpty()
        return Did((0 until job.total).map { i ->
            val s = plan.getOrNull(i) ?: done[i]; val open = s?.word("package").orEmpty()
            if (open.isNotEmpty()) "Mở " + LiveWork.app(app, open) else WorkWords.step(s?.word("action")?.takeIf { it.isNotEmpty() })
        }, done.mapValues { it.value["elapsed_ms"]?.asLong ?: 0L })
    }
    private fun stepRows(list: LinearLayout, job: JobLine, did: Did) {
        list.removeAllViews(); val wide = LinearLayout.LayoutParams(-1, -2)
        list.addView(StepsBar(this).apply { show(job.total, job.done, job.running) }, wide); list.addView(kit.word(if (job.running) job.where + "." else job.result, 16f, kit.medium).apply { setPadding(0, kit.dp(12), 0, kit.dp(12)) })
        list.addView(kit.plate().apply {
            for (i in 0 until job.total) {
                val done = did.took[i]; val passed = done != null || i < job.done; val here = !passed && i == job.done; val live = here && job.running
                val lead = FrameLayout(context).apply {
                    addView(if (passed || live) Well(context, if (live) R.drawable.home_nav_jobs else R.drawable.ic_check, if (live) Look.RUN else Look.GOOD) else kit.word("${i + 1}", 16f, kit.bold, if (here) Ink.GOLD else Ink.DIM).apply { gravity = Gravity.CENTER; background = kit.shape(Ink.WELL, 11, if (here) Ink.GOLD else 0xFF2C6650.toInt()) }, FrameLayout.LayoutParams(kit.dp(38), kit.dp(38), Gravity.CENTER))
                }
                val name = did.names.getOrNull(i) ?: (if (live) job.action else null) ?: "Bước ${i + 1}"
                addView(kit.row(null, name, if (live) "Đang làm" else if (here) "Dừng ở đây" else null, if (here && !live) Look.WAIT else Look.PLAIN, kit.word(if (done != null) JobLine.span(done) else if (passed) "Xong" else if (here) "" else if (job.running) "Sắp tới" else "Chưa làm", 15f, kit.regular, Ink.SOFT), lead).apply { minimumHeight = kit.dp(58) }, wide)
            }
        }, wide)
        val under = LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(16) }; val saved = NativeJobEngine.get(app).saved
        if (job.running) { list.addView(kit.pills(kit.pill("Dừng lại", ruby = true) { stop(job); close() }), under); return }
        val again = if (saved.has(job.id)) kit.pill("Đã lưu, mở để chạy lại", main = true) { close(); go(Place.JOBS); (page as? JobsPage)?.opened(job.id) } else if (saved.holds(job.id)) kit.pill("Lưu để chạy lại", main = true) { keep(job) } else null
        if (again == null) list.addView(kit.word("Các bước của tiến trình này không còn trong bộ nhớ, nên không lưu để chạy lại được.", 15f, kit.regular, Ink.SOFT), LinearLayout.LayoutParams(under))
        list.addView(kit.pills(*listOfNotNull(again, kit.pill("Xoá khỏi lịch sử") { forget(job) }).toTypedArray()), under)
    }
    private fun forget(job: JobLine) { close(); (page as? JobsPage)?.forgot(job.id); run("Đang xoá…", { NativeJobEngine.get(app).forget(job.id) }) { feel.play("off"); say("Đã xoá “${job.title}” khỏi lịch sử."); reread() } }
    /** What the job types is written down here, and only because the owner asks for it. */
    private fun keep(job: JobLine) = sheet("Lưu để chạy lại", "App sẽ giữ từng bước trên máy này, kể cả chữ đã gõ. Sau này bạn bấm là chạy, không cần AI.") {
        val field = kit.field("Tên").apply { setText(job.title); setSelection(text.length) }; addView(field, LinearLayout.LayoutParams(-1, -2))
        addView(kit.pills(kit.pill("Lưu", main = true) {
            val name = field.text.toString().trim(); if (name.isEmpty()) return@pill
            val done = NativeJobEngine.get(app).saved.save(job.id, name) != null; close(); feel.play(if (done) "done" else "need")
            say(if (done) "Đã lưu “$name” ở trang Tiến trình." else "Các bước không còn trong bộ nhớ nên chưa lưu được."); reread()
        }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(16) })
    }

    /** The owner picks the metal and how long it rings; every touch here is heard at once. */
    override fun sounds() {
        val list = panel("Âm thanh", "Chạm để nghe thử. Tiếng to nhỏ theo âm lượng nhạc của máy."); val paint = ArrayList<() -> Unit>(); var tour = 0
        fun choice(view: View, words: List<Pair<TextView, Int>>, on: (() -> Boolean)?, pick: () -> Unit) {
            view.setOnClickListener { tour++; pick(); soundIcon(); paint.forEach { it() } }
            paint += { val chosen = on?.invoke() ?: false; view.background = kit.touch(if (chosen) kit.sheen(Ink.PEARLS, 16) else kit.shape(Ink.PLATE, 16, Ink.LINE), chosen); view.isSelected = chosen
                if (on != null) view.stateDescription = if (chosen) "Đang chọn" else "Chưa chọn"; words.forEach { (w, plain) -> w.setTextColor(if (chosen) Ink.DARK else plain) } }
        }
        for (tone in Tone.values()) {
            val name = kit.word(tone.label, 16.5f, kit.bold); val about = kit.word(tone.about, 15f)
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(64); setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(10)); addView(name); addView(about) }
            choice(row, listOf(name to Ink.LIGHT, about to Ink.SOFT), { feel.sound && feel.tone == tone }) { feel.choose(tone = tone) }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(8) })
        }
        fun line(items: List<Triple<String, (() -> Boolean)?, () -> Unit>>, top: Int) = list.addView(LinearLayout(this).apply {
            isBaselineAligned = false
            for ((i, item) in items.withIndex()) {
                val w = kit.word(item.first, 15.5f, kit.bold).apply { gravity = Gravity.CENTER; minimumHeight = kit.dp(50); setPadding(kit.dp(8), kit.dp(8), kit.dp(8), kit.dp(8)) }
                choice(w, listOf(w to Ink.LIGHT), item.second, item.third); addView(w, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = kit.dp(8) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(top) })
        line(Ringing.values().map { r -> Triple(r.label, { feel.sound && feel.ringing == r }, { feel.choose(ringing = r) }) }, 8)
        line(listOf(Triple("Nghe thử một lượt", null, { if (!feel.sound) feel.choose(); val mine = tour; for ((at, name, k) in TOUR) main.postDelayed({ if (tour == mine) feel.play(name, k) }, at) }),
            Triple("Tắt tiếng", { !feel.sound }, { feel.sound = false })), 16)
        paint.forEach { it() }; slide(list) { tour++; now?.let { render() } }
    }

    /** Only for a first opening: the local connection needs its token once. */
    private fun askToken() {
        val input = kit.field("64 ký tự", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val list = panel("Mã kết nối", "Chỉ nhập một lần. AI phải có đúng mã này mới vào được máy.")
        list.addView(input, LinearLayout.LayoutParams(-1, -2)); val wrong = kit.word("Mã chưa đúng: cần 64 ký tự từ 0 đến 9 và a đến f.", 15f, kit.medium, Ink.GOLD).apply { isVisible = false; setPadding(0, kit.dp(8), 0, 0) }; list.addView(wrong)
        list.addView(kit.pills(kit.pill("Bắt đầu", main = true) {
            val token = input.text.toString().trim()
            if (!token.matches(Regex("[0-9a-f]{64}"))) { wrong.isVisible = true; return@pill }
            prefs.edit().putString("token", token).apply(); close(); ConnectionForegroundService.open(this)
            runCatching { ContextCompat.startForegroundService(this, Intent(this, ConnectionForegroundService::class.java)
                .putExtra(ConnectionForegroundService.EXTRA_PORT, 8765).putExtra(ConnectionForegroundService.EXTRA_TOKEN, token)) }.onFailure { say("Dịch vụ chưa khởi động được.") }
        }, kit.pill("Để sau") { close() }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(16) })
        slide(list, secret = true)
    }

    private companion object {
        /** One whole job by ear: a touch, a press, four steps and the end. */
        val TOUR = listOf(Triple(0L, "ring", 1), Triple(1300L, "press", 0), Triple(2000L, "step", 0), Triple(2800L, "step", 1), Triple(3600L, "step", 2), Triple(4400L, "step", 3), Triple(5200L, "done", 0))
    }
}
