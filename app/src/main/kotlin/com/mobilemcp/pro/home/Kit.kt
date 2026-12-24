package com.mobilemcp.pro.home

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import com.google.android.material.chip.ChipGroup
import com.mobilemcp.pro.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** The colours of every page: pearl on emerald, gold for what waits for the owner. */
internal object Ink {
    const val LIGHT = 0xFFFFF6E9.toInt(); const val SOFT = 0xFFD9EBE1.toInt(); const val DIM = 0xFFA8C9BA.toInt(); const val DARK = 0xFF0A2A20.toInt()
    const val GROUND = 0xFF042E22.toInt(); const val PLATE = 0xFF0A3C2D.toInt(); const val RAISED = 0xFF15543F.toInt(); const val WELL = 0xFF06291F.toInt()
    const val LINE = 0xFF1E624A.toInt(); const val GOLD = 0xFFFFD27A.toInt(); const val RUBY = 0xFFB4232E.toInt(); const val ROSE = 0xFFFFB4AE.toInt()
    val PEARLS = intArrayOf(0xFFFFC9D8.toInt(), 0xFFC9C8FF.toInt(), 0xFF96ECDC.toInt())
    val SHEEN = intArrayOf(0xFFFFE3DC.toInt(), 0xFFFFC9D8.toInt(), 0xFFC9C8FF.toInt(), 0xFF96ECDC.toInt(), 0xFFE2F5B4.toInt())
}
/** How a thing is doing. RUN is the only one that moves: whatever turns is running. */
internal enum class Look { PLAIN, RUN, GOOD, WAIT, OFF }

/** The parts every page is made of. */
internal class Kit(val c: Context) {
    private val density = c.resources.displayMetrics.density
    fun px(n: Number) = n.toFloat() * density
    fun dp(n: Number) = px(n).toInt()
    fun font(id: Int) = ResourcesCompat.getFont(c, id)
    val regular = R.font.be_vietnam_regular; val medium = R.font.be_vietnam_medium; val bold = R.font.be_vietnam_semibold

    fun word(value: CharSequence, size: Float, font: Int = regular, colour: Int = Ink.LIGHT) = TextView(c).apply { text = value; textSize = size; typeface = font(font); setTextColor(colour) }
    fun shape(colour: Int, corner: Number, line: Int? = null) = GradientDrawable().apply { setColor(colour); cornerRadius = px(corner); line?.let { setStroke(dp(1), it) } }
    fun sheen(colours: IntArray, corner: Number) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colours).apply { cornerRadius = px(corner) }
    fun touch(face: android.graphics.drawable.Drawable?, light: Boolean = false, corner: Number = 20) = RippleDrawable(ColorStateList.valueOf(if (light) 0x33000000 else 0x26FFFFFF), face, if (face == null) shape(Color.WHITE, corner) else null)

    /** A solid plate holding rows, so words never lie on the pattern of the stone. */
    fun plate() = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; background = shape(Ink.PLATE, 20, Ink.LINE); clipToOutline = true
        dividerDrawable = GradientDrawable().apply { setColor(Ink.LINE); setSize(0, dp(1)) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }
    fun section(title: String, end: View? = null) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(40); setPadding(dp(4), dp(14), dp(4), dp(6))
        addView(word(title, 17f, bold).apply { ViewCompat.setAccessibilityHeading(this, true) }, LinearLayout.LayoutParams(0, -2, 1f)); end?.let { addView(it) }
    }

    /** What a section's name can carry at its end: one quiet thing to touch. */
    fun link(label: String, click: () -> Unit) = word(label, 15f, bold, Ink.SOFT).apply { gravity = Gravity.CENTER; minHeight = dp(44); minWidth = dp(48); setPadding(dp(12), 0, dp(4), 0); setOnClickListener { click() } }

    /** One line of a plate: a sign, what it is, how it is, and what a touch does. */
    fun row(icon: Int?, title: CharSequence, about: CharSequence? = null, look: Look = Look.PLAIN, end: View? = null, lead: View? = null, click: (() -> Unit)? = null): LinearLayout = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(68); setPadding(dp(14), dp(11), dp(14), dp(11))
        (lead ?: icon?.let { Well(c, it, look) })?.let { addView(it, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(14) }) }
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; addView(word(title, 16.5f, bold))
            if (!about.isNullOrEmpty()) addView(word(about, 15f, regular, if (look == Look.WAIT) Ink.GOLD else Ink.SOFT).apply { setPadding(0, dp(2), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val tail = end ?: if (click != null) sign(R.drawable.ic_next, Ink.DIM, 20) else null
        tail?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) }) }
        if (click != null) { background = touch(null, corner = 20); setOnClickListener { click() } }
    }
    fun sign(icon: Int, colour: Int, size: Int = 24) = ImageView(c).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(colour); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; minimumWidth = dp(size); minimumHeight = dp(size); maxWidth = dp(size) }

    fun toggle(icon: Int?, title: String, about: String?, on: Boolean, look: Look = Look.PLAIN, change: (Boolean) -> Unit): LinearLayout {
        val knob = SwitchCompat(c).apply {
            isChecked = on; showText = false; thumbDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setSize(dp(26), dp(26)); setColor(Ink.LIGHT); setStroke(dp(3), Color.TRANSPARENT) }
            trackDrawable = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_checked), sheen(Ink.PEARLS, 15).apply { setSize(dp(52), dp(30)) }); addState(intArrayOf(), shape(Ink.WELL, 15, 0xFF6FA08B.toInt()).apply { setSize(dp(52), dp(30)) }) }
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ink.DARK, Ink.DIM)); switchMinWidth = dp(52)
            isClickable = false; isFocusable = false; background = null; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return row(icon, title, about, look, knob) { knob.isChecked = !knob.isChecked; change(knob.isChecked) }.apply {
            ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Switch"; info.isCheckable = true; info.isChecked = knob.isChecked
                }
            })
        }
    }

    /** [main] is the one thing to do here; the others stay quieter. */
    fun pill(label: String, main: Boolean = false, ruby: Boolean = false, click: () -> Unit) = word(label, 15.5f, bold, if (ruby) Color.WHITE else if (main) Ink.DARK else Ink.LIGHT).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(18), dp(8), dp(18), dp(8))
        background = touch(if (ruby) shape(Ink.RUBY, 24) else if (main) sheen(Ink.SHEEN, 24) else shape(Ink.RAISED, 24, 0xFF2C7D61.toInt()), main); setOnClickListener { click() }
        ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button" }
        })
    }
    fun pills(vararg items: View) = ChipGroup(c).apply { chipSpacingHorizontal = dp(8); chipSpacingVertical = dp(8); items.forEach { addView(it, ViewGroup.LayoutParams(-2, -2)) } }
    /** Buttons under the row they belong to, in line with its words. */
    fun under(vararg items: View) = FrameLayout(c).apply { tag = UNDER; setPadding(dp(72), 0, dp(14), dp(14)); addView(pills(*items)) }

    fun field(hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) = EditText(c).apply {
        this.hint = hint; inputType = type; isSingleLine = true; textSize = 16f; typeface = font(regular); setTextColor(Ink.LIGHT); setHintTextColor(Ink.DIM); minHeight = dp(54); setPadding(dp(16), dp(10), dp(16), dp(10))
        background = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), shape(Ink.WELL, 16, Ink.GOLD)); addState(intArrayOf(), shape(Ink.WELL, 16, 0xFF3C7F68.toInt())) }
    }
    fun gap(height: Number) = View(c).apply { layoutParams = LinearLayout.LayoutParams(-1, dp(height)) }

    /** A job drawn small: one petal per step, gold where it did not get to. */
    fun emblem(job: JobLine?, size: Int): Bitmap = emblems.getOrPut("${job?.id}|${job?.done}|${job?.state}|$size") {
        val side = dp(size); val image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888); val g = Canvas(image); g.scale(side / 60f, side / 60f)
        val rnd = Seeded(job?.id?.hashCode() ?: 5); val n = min(24, job?.total ?: 1); val done = min(24, job?.done ?: 1); val e = FloatArray(3); val paint = Paint(Paint.ANTI_ALIAS_FLAG); val path = Path()
        for (i in 0 until 260) {
            petal(i, n, rnd.next(), rnd.next() * 2 - 1, e); if (job == null) e[1] = (e[1] - 0.17f) / 0.83f
            val left = job != null && e[0] >= done; val r = e[1] * 25 * (if (left) 1.04f + rnd.next() * 0.2f else 1f); val x = 30 + cos(e[2]) * r; val y = 30 + sin(e[2]) * r; val s = 1.1f + rnd.next() * 1.3f; val turn = rnd.next() * TAU
            val hue = (((cos(e[2]) * 0.4f + sin(e[2]) * 0.5f + rnd.next() * 0.25f + 3) % 1f) * 64).toInt().coerceIn(0, 63); val v = (if (left) GOLD else PEARL)[hue * 16 + (if (job == null) 8 else 7) + (rnd.next() * 6).toInt()]
            paint.color = Color.rgb(v and 255, v shr 8 and 255, v shr 16 and 255); path.rewind()
            for (j in 0 until 4) { val b = turn + j * TAU / 4 + rnd.next() * 0.4f; if (j == 0) path.moveTo(x + cos(b) * s, y + sin(b) * s) else path.lineTo(x + cos(b) * s, y + sin(b) * s) }
            path.close(); g.drawPath(path, paint)
        }
        image
    }
    private val emblems = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 80 }
    fun emblemView(job: JobLine, size: Int = 44) = ImageView(c).apply { setImageBitmap(emblem(job, size)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
}

/** A sign set in a small emerald cut. Its rim says how the thing is doing, and turns while it runs. */
internal class Well(c: Context, icon: Int, look: Look = Look.PLAIN) : View(c) {
    private val sign = c.getDrawable(icon)!!.mutate(); private val path = Path(); private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val turn = Matrix(); private var sweep: SweepGradient? = null; private val moves = ValueAnimator.areAnimatorsEnabled()
    var look = look; set(value) { if (field != value) { field = value; dress(); invalidate() } }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; fill.color = Ink.WELL }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = min(w, h).toFloat(); val i = s * 0.05f; val cut = s * 0.27f; path.rewind()
        path.moveTo(i + cut, i); path.lineTo(s - i - cut, i); path.lineTo(s - i, i + cut); path.lineTo(s - i, s - i - cut); path.lineTo(s - i - cut, s - i); path.lineTo(i + cut, s - i); path.lineTo(i, s - i - cut); path.lineTo(i, i + cut); path.close()
        val p = (s * 0.25f).toInt(); sign.setBounds(p, p, s.toInt() - p, s.toInt() - p); dress()
    }
    private fun dress() {
        if (width == 0) return
        rim.shader = null; rim.strokeWidth = min(width, height) * (if (look == Look.RUN) 0.075f else 0.04f); sweep = null
        when (look) {
            Look.RUN -> { sweep = SweepGradient(width / 2f, height / 2f, intArrayOf(0x20CFE6DA, 0x40CFE6DA, Ink.PEARLS[2], Ink.PEARLS[1], Ink.PEARLS[0], Color.WHITE, 0x20CFE6DA), floatArrayOf(0f, 0.35f, 0.6f, 0.75f, 0.88f, 0.98f, 1f)); rim.shader = sweep }
            Look.GOOD -> rim.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Ink.PEARLS, null, Shader.TileMode.CLAMP)
            Look.WAIT -> rim.color = Ink.GOLD
            Look.PLAIN -> rim.color = 0xFF6FA08B.toInt()
            Look.OFF -> rim.color = 0xFF2C6650.toInt()
        }
        sign.setTint(if (look == Look.WAIT) Ink.GOLD else if (look == Look.OFF) Ink.DIM else Ink.LIGHT)
    }
    override fun onDraw(g: Canvas) {
        sweep?.let { turn.setRotate(if (moves) (android.os.SystemClock.uptimeMillis() % 1400) * 360f / 1400 else 0f, width / 2f, height / 2f); it.setLocalMatrix(turn); rim.shader = it }
        g.drawPath(path, fill); g.drawPath(path, rim); sign.draw(g)
        if (sweep != null && moves) postInvalidateDelayed(24)
    }
}

/** One field per step: pearl when done, gold and breathing for the one under way, dark for what is to come. */
internal class StepsBar(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private var total = 1; private var done = 0; private var live = false; private var sheen: Shader? = null
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun show(total: Int, done: Int, live: Boolean) { if (total == this.total && done == this.done && live == this.live) return; this.total = total; this.done = done; this.live = live; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (10 * resources.displayMetrics.density).toInt())
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { sheen = LinearGradient(0f, 0f, w.toFloat(), 0f, Ink.SHEEN, null, Shader.TileMode.CLAMP) }
    override fun onDraw(g: Canvas) {
        val gap = if (total > 40) 0f else min(5 * resources.displayMetrics.density, width / total * 0.25f); val each = (width - gap * (total - 1)) / total; val r = height / 2f
        for (i in 0 until total) {
            paint.shader = null; paint.alpha = 255
            when { i < done -> paint.shader = sheen; i == done && live -> { paint.color = Ink.GOLD; paint.alpha = if (ValueAnimator.areAnimatorsEnabled()) (170 + 85 * sin(android.os.SystemClock.uptimeMillis() / 260.0)).toInt() else 255 }; else -> paint.color = 0xFF1C5B46.toInt() }
            val x = i * (each + gap); g.drawRoundRect(x, 0f, x + each, height.toFloat(), r, r, paint)
        }
        if (live && ValueAnimator.areAnimatorsEnabled()) postInvalidateDelayed(32)
    }
}

/** How long something has been going on, counting by itself. */
internal class Since(c: Context, private val from: Long, private val before: String = "") : androidx.appcompat.widget.AppCompatTextView(c) {
    private val beat = object : Runnable { override fun run() { text = before + span(System.currentTimeMillis() - from); postDelayed(this, 1000) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); beat.run() }
    override fun onDetachedFromWindow() { removeCallbacks(beat); super.onDetachedFromWindow() }
    companion object {
        fun span(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return when { s < 60 -> "$s giây"; s < 3600 -> "${s / 60} phút " + "%02d".format(s % 60); s < 86400 -> "${s / 3600} giờ " + "%02d".format(s % 3600 / 60); else -> "${s / 86400} ngày" }
        }
    }
}

/** Marks the buttons that belong to the row above them, so no line parts the two. */
internal const val UNDER = "under"

internal val com.mobilemcp.pro.service.Where.icon: Int get() = when (this) {
    com.mobilemcp.pro.service.Where.SCREEN -> R.drawable.home_screen; com.mobilemcp.pro.service.Where.SHELL -> R.drawable.home_adb; com.mobilemcp.pro.service.Where.DEBIAN -> R.drawable.home_debian
    com.mobilemcp.pro.service.Where.PHONE -> R.drawable.home_nav_tools; com.mobilemcp.pro.service.Where.NETWORK -> R.drawable.ic_net
}
internal val Way.icon: Int get() = when (this) { Way.REMOTE -> R.drawable.home_remote; Way.SCREEN -> R.drawable.home_screen; Way.ADB -> R.drawable.home_adb; Way.DEBIAN -> R.drawable.home_debian }
