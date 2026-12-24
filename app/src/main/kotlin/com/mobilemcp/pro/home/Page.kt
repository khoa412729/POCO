package com.mobilemcp.pro.home

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.NativeCapabilities

/** The pages of the app, each under one of the four tabs. */
internal enum class Place(val tab: String, val sign: Sign?) {
    HOME("home", null), JOBS("jobs", Sign.JOBS), TOOLS("tools", Sign.TOOLS), SETTINGS("settings", Sign.SETTINGS),
    WIRELESS("tools", Sign.ADB), FILES("tools", Sign.FILES);
    val inner get() = this in setOf(WIRELESS, FILES)
    companion object { fun of(name: String?) = values().firstOrNull { it.name.equals(name, true) } ?: HOME }
}

/** What a page may ask of the screen it stands in. */
internal interface Host {
    val screen: AppCompatActivity
    val kit: Kit
    val feel: HomeFeel
    fun go(to: Place)
    fun act(act: Act)
    /** Runs [work] beside the screen with [waiting] at the foot, then shows its result. A failure is told in words. */
    fun <T> run(waiting: String, work: () -> T, show: (T) -> Unit)
    fun say(message: String?, lasting: Boolean = false)
    fun sheet(title: String, about: String? = null, build: LinearLayout.() -> Unit)
    fun close()
    fun stop(job: JobLine)
    fun steps(job: JobLine)
    fun sounds()
    fun folder()
    /** Android's own picker, for a photo from the gallery. */
    fun pick(then: (android.net.Uri) -> Unit)
    fun reread()
}

internal abstract class Page(protected val host: Host) {
    protected val kit = host.kit
    protected val c: AppCompatActivity get() = host.screen
    val body = LinearLayout(host.screen).apply { orientation = LinearLayout.VERTICAL }
    abstract val title: String
    /** The one sentence beside the page's name. */
    abstract fun line(now: Snapshot): String
    /** What only this page needs, read beside the screen, at most every [every] milliseconds. */
    open val every = 700L
    open fun read(app: Context): Any? = null
    abstract fun show(now: Snapshot, seen: Any?)

    /** A piece of the page that is built again only when what it shows has changed, so a touch never lands on a row that just moved. */
    protected inner class Slot {
        private val view = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }; private var key: Any? = null
        init { body.addView(view, LinearLayout.LayoutParams(-1, -2)) }
        fun fill(key: Any, build: LinearLayout.() -> Unit) { if (this.key == key) return; this.key = key; view.removeAllViews(); view.build() }
    }
    protected fun LinearLayout.put(v: View, top: Int = 0) {
        val row = if (v.tag == UNDER && childCount > 0 && showDividers != LinearLayout.SHOW_DIVIDER_NONE) getChildAt(childCount - 1) else null
        if (row == null) { addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(top) }); return }
        removeView(row); addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(row, LinearLayout.LayoutParams(-1, -2)); addView(v, LinearLayout.LayoutParams(-1, -2)) }, LinearLayout.LayoutParams(-1, -2))
    }
    protected fun LinearLayout.plate(build: LinearLayout.() -> Unit) = put(kit.plate().apply(build))

    /** One operation of the phone, shown to the owner as work like any other. */
    protected fun cap(op: String, vararg args: Pair<String, Any?>): JsonObject {
        val r = answer(op, args); if (!r.success) throw refused(r)
        return checkNotNull(r.data)
    }
    /** The phone's own report, which says what happened also when the action did not succeed. */
    protected fun report(op: String, vararg args: Pair<String, Any?>): JsonObject = answer(op, args).let { it.data?.takeUnless { d -> !it.success && d.has("cause") } ?: throw refused(it) }
    protected fun debian(vararg args: Pair<String, Any?>): JsonObject = report("computing", *args)
    /** A copy to or from Debian, which has to have worked. */
    protected fun move(action: String, local: String, remote: String) { debian("action" to action, "local" to local, "remote" to remote).word("error").let { if (it.isNotEmpty()) throw Refused(it, "") } }
    /** One question or order of the owner's to Debian, and what it printed. The foot of the page tells of it; it is no work of the AI's, and no job for Debian's log. */
    protected fun guest(command: String): String {
        val r = quiet(c.applicationContext, "computing", "action" to "exec", "command" to command, "direct" to true) ?: throw Refused("DEBIAN_REFUSED", "")
        if (r["exit_code"]?.takeIf { it.isJsonPrimitive }?.asInt != 0) throw Refused(r.word("error").ifEmpty { "DEBIAN_REFUSED" }, r.word("stderr"))
        return r.word("stdout")
    }
    protected fun copied(name: String, value: String) { c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(name, value)); host.close(); host.say("Đã chép.") }
    /** Something to read whole, and to take along. */
    protected fun text(title: String, value: String) = host.sheet(title) {
        put(kit.word(value, 16f).apply { setTextIsSelectable(true); setLineSpacing(kit.px(3), 1f) })
        put(kit.pills(kit.pill("Chép", main = true) { copied(title, value) }, kit.pill("Đóng") { host.close() }), 16)
    }
    protected fun found(words: String) { if (words.isBlank()) { host.feel.play("need"); host.say("Không thấy chữ nào trong ảnh này.") } else { host.feel.play("done"); text("Chữ trong ảnh", words) } }
    /** Something slow to read, looked at beside the state of the phone, at most every [every] milliseconds and never twice at once. */
    protected inner class Beside<T>(private val every: Long, private val work: (Context) -> T?) {
        @Volatile var value: T? = null; private set
        @Volatile private var busy = false; @Volatile private var at = 0L
        fun ask(app: Context, wanted: Boolean = true): T? {
            val now = android.os.SystemClock.elapsedRealtime()
            if (wanted && !busy && (at == 0L || now - at >= every)) { busy = true; at = now; kotlin.concurrent.thread(name = "home-beside") { try { runCatching { work(app) }.getOrNull()?.let { value = it } } finally { busy = false } } }
            return value
        }
        fun again() { at = 0L }
    }
    private fun refused(r: CommandResponse) = Refused(r.code, (r.data?.word("cause").orEmpty() + " " + r.error.orEmpty()).trim())
    private fun answer(op: String, args: Array<out Pair<String, Any?>>) = ask(c.applicationContext, CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to op, *args)))

    companion object {
        fun ask(app: Context, r: CommandRequest): CommandResponse {
            val seen = LiveWork.begin(app, r); var fine = false
            return try { NativeCapabilities.get(app).handle(r).also { fine = it.success } } finally { LiveWork.end(seen, fine) }
        }
        /** The same for Debian: its answer, or null when it gave none. */
        fun heard(app: Context, command: String): String? = quiet(app, "computing", "action" to "exec", "command" to command, "direct" to true)?.takeIf { it["exit_code"]?.takeIf { x -> x.isJsonPrimitive }?.asInt == 0 }?.word("stdout")
        /** Reading a list for the screen is not work to report. */
        fun quiet(app: Context, op: String, vararg args: Pair<String, Any?>): JsonObject? =
            runCatching { NativeCapabilities.get(app).handle(CommandRequest(null, "capability", NativeCapabilities.objectOf("op" to op, *args))).data }.getOrNull()
        fun reason(e: Throwable): String = if (e is Refused) Failed.words(e.code, e.behind) else Failed.words(null, generateSequence(e) { it.cause }.joinToString(" ") { it.javaClass.simpleName + " " + it.message.orEmpty() })
    }
    /** The phone's own answer that something was not done: its code, and the kind of error behind it. */
    private class Refused(val code: String?, val behind: String) : Exception(code)
}
internal fun JsonObject.word(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
internal fun JsonObject.yes(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asBoolean == true
internal fun JsonObject.rows(k: String) = getAsJsonArray(k)?.map { it.asJsonObject }.orEmpty()
