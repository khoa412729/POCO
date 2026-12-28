package com.mobilemcp.pro.home

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.mobilemcp.pro.R
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.service.ConnectionForegroundService
import com.mobilemcp.pro.service.HiddenScreens
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.MobileAccessibilityService
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.NativeJobEngine
import com.mobilemcp.pro.service.PartState
import com.mobilemcp.pro.service.SavedJob
import com.mobilemcp.pro.service.Where
import com.mobilemcp.pro.service.routeCommand
import java.util.UUID

/** Everything at work on this phone, then everything that was. */
internal class JobsPage(host: Host) : Page(host) {
    override val title = "Tiến trình"
    override fun line(now: Snapshot) = when (val n = Guest.once(now.doing, logged).run { first.size + second.size }) { 0 -> "Không có gì đang chạy"; 1 -> "Một tiến trình đang chạy"; else -> "$n tiến trình đang chạy cùng lúc" }
    private var logged: List<GuestJob> = emptyList()

    private val filter = Slot(); private val live = Slot(); private val hidden = Slot(); private val kept = Slot(); private val linux = Slot(); private val behind = Slot(); private val over = Slot()
    private var query = ""; private var only: Boolean? = null; private var more = 0; private var older: List<JobLine> = emptyList(); private var total = 0
    private var latest: Snapshot? = null; private var wide = false; private var sourceFilter: Where? = null
    private val search = kit.field("Tìm theo tên hoặc ứng dụng").apply { doAfterTextChanged { query = it.toString().trim(); rows() } }
    private val wipe = kit.link("Xoá hết") { clear("Xoá lịch sử tiến trình?", "Mọi tiến trình đã xong hoặc đã dừng sẽ mất khỏi danh sách. Cái đang chạy và cái bạn đã lưu để chạy lại vẫn còn.", "Đã xoá lịch sử tiến trình.") { NativeJobEngine.get(c.applicationContext).forget(); older = emptyList(); more = 0 } }
    private val chips = LinearLayout(c); private val head = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val list = Slot().also {
        body.addView(head, body.childCount - 1)
        head.addView(kit.section("Tiến trình nhiều bước", wipe)); head.put(search); head.put(chips, 10); head.addView(kit.gap(10))
    }
    private class Seen(val saved: List<SavedJob>, val linux: List<GuestJob>?, val screens: List<HiddenShot>)
    private val screens = Beside(900L) { HiddenScreens.list().map { HiddenShot(it, HiddenScreens.picture(it, SHOT)) } }
    private val log = Beside(8000L) { app -> heard(app, Guest.JOBS)?.let(Guest::jobs) }
    override fun read(app: Context): Any? = Seen(NativeJobEngine.get(app).saved.all(),
        if (latest?.state?.part(Way.DEBIAN)?.state == PartState.READY) log.ask(app) else null, screens.ask(app).orEmpty())

    override fun show(now: Snapshot, seen: Any?) {
        latest = now; total = now.total; val extra = seen as? Seen; val shots = extra?.screens.orEmpty(); val screens = shots.joinToString { "${it.window.window}${it.window.app}" }
        logged = if (now.state.stopped) emptyList() else extra?.linux.orEmpty().filter { it.running }; val (allDoing, allInside) = Guest.once(now.doing, logged); val busy = allDoing.isNotEmpty() || allInside.isNotEmpty()
        val doing = allDoing.filter { sourceFilter == null || it.where == sourceFilter }; val inside = if (sourceFilter == null || sourceFilter == Where.DEBIAN) allInside else emptyList()
        filter.fill(sourceFilter ?: "all") {
            addView(kit.section("Môi trường"))
            put(kit.pills(*listOf(null to "Tất cả", Where.PHONE to "Android native", Where.SCREEN to "Màn hình", Where.SHELL to "ADB", Where.DEBIAN to "Debian", Where.NETWORK to "Mạng").map { (w, label) -> kit.pill(label, main = sourceFilter == w) { sourceFilter = w; host.reread() } }.toTypedArray()))
        }
        live.fill(sourceFilter.toString() + doing.joinToString { it.title + it.about + it.since + it.job?.done } + inside.joinToString { it.first.id + it.second } + now.state.stopped + now.state.stoppedWords + (if (busy) screens else "")) {
            addView(kit.section("Đang chạy"))
            plate {
                if (now.state.stopped) { put(kit.row(R.drawable.home_power, "Đã ngắt kết nối", now.state.stoppedWords, Look.OFF)); put(kit.under(kit.pill(Act.RECONNECT.label, main = true) { host.act(Act.RECONNECT) })) }
                else if (!busy) put(kit.row(R.drawable.ic_check, "Không có gì đang chạy", "AI làm gì trên máy này sẽ hiện ở đây ngay lúc đó."))
                else if (doing.isEmpty() && inside.isEmpty()) put(kit.row(null, "Không có tác vụ trong môi trường này"))
                for (d in doing) put(work(d))
                for ((j, afar) in inside) put(kit.row(R.drawable.home_debian, j.title, (j.tools?.let { "$it · " } ?: "") + "Trong Debian" + (if (afar) " · gửi từ xa" else "") + ". Chạm để xem hoặc dừng", Look.RUN, Since(c, j.created).apply { dress() }) { inDebian(j) })
                if (busy) for (s in shots) screen(s)
            }
        }
        hidden.fill(if (busy) "" else screens) { if (!busy && shots.isNotEmpty()) { addView(kit.section("Màn hình ẩn")); plate { for (s in shots) screen(s) } } }
        for (s in shots) { views[s.window.window]?.show(called(s), s); large?.takeIf { it.first == s.window.window }?.second?.show(called(s), s) }
        val s = now.state
        debian(extra?.linux.orEmpty().filter { !it.running && (sourceFilter == null || sourceFilter == Where.DEBIAN) }); saved(extra?.saved.orEmpty())
        behind.fill(Way.values().joinToString { s.word(it, now.used(it)) + s.why(it) } + now.waiting.joinToString { it.title + it.since }) {
            if (now.waiting.isNotEmpty()) {
                addView(kit.section("Chờ sẵn trong nền"))
                plate {
                    for (d in now.waiting) put(kit.row(d.where.icon, d.title, "Đang mở trong Debian, chưa chạy lệnh nào", Look.GOOD, Since(c, d.since).apply { dress() }))
                }
            }
            if (s.stopped) return@fill
            addView(kit.section("Hạ tầng thực thi"))
            plate {
                for (w in Way.values()) {
                    val bad = s.off(w); val p = s.part(w)
                    put(kit.row(w.icon, HomeState.NAMES.getValue(w), if (s.absent(w)) "Chưa cài" else if (bad) s.why(w) else if (p.state == PartState.STARTING) "Đang nối" else s.works(w), if (bad) Look.WAIT else if (s.absent(w)) Look.OFF else if (now.used(w)) Look.RUN else Look.GOOD,
                        if (bad || s.absent(w)) null else kit.word(s.word(w, now.used(w)), 15f, kit.medium, if (now.used(w)) Ink.GOLD else Ink.SOFT), click = if (bad) ({ host.act(s.way(w).first!!) }) else null))
                }
            }
        }
        val quick = now.past.filter { it.job == null && (sourceFilter == null || it.where == sourceFilter) }
        over.fill(quick.take(if (wide) 40 else 5).joinToString { it.title + it.result + Past.ago(it.at) } + wide + quick.size) {
            if (quick.isEmpty()) return@fill
            addView(kit.section("Lệnh vừa chạy", kit.link("Xoá hết") { LiveWork.forget(); wide = false; host.feel.play("off"); host.say("Đã xoá danh sách lệnh."); host.reread() }))
            plate {
                for (p in quick.take(if (wide) 40 else 5)) put(kit.row(p.where.icon, p.title, p.result, if (p.fine) Look.PLAIN else Look.WAIT, kit.word(Past.ago(p.at), 14.5f, kit.regular, Ink.DIM)))
                if (quick.size > 5) put(kit.pill(if (wide) "Thu gọn" else "Xem cả ${quick.size} lệnh") { wide = !wide; latest?.let { show(it, seen) } }.apply { background = kit.touch(null, corner = 0) })
            }
        }
        rows()
    }
    // The hidden screen.
    private val views = HashMap<Int, HiddenView>(); private var large: Pair<Int, HiddenView>? = null
    private fun called(s: HiddenShot) = LiveWork.app(c.applicationContext, s.window.app!!)
    private fun LinearLayout.screen(s: HiddenShot) {
        val view = HiddenView(kit, 300f); views[s.window.window] = view
        put(kit.row(R.drawable.home_screen, called(s) + " trên màn hình ẩn", "Mở riêng để không chiếm màn hình của bạn. Chạm để xem lớn", Look.GOOD) { enlarge(s) })
        put(android.widget.FrameLayout(c).apply { tag = UNDER; setPadding(kit.dp(72), 0, kit.dp(14), kit.dp(14)); addView(view, android.widget.FrameLayout.LayoutParams(-2, -2)); setOnClickListener { enlarge(s) } })
    }
    private fun enlarge(s: HiddenShot) { host.feel.play("press"); host.sheet(called(s), "Màn hình ẩn, hình tự đổi theo. Chỉ xem, không chạm được.") {
        val view = HiddenView(kit, 620f); large = s.window.window to view; view.show(called(s), s); addView(view, LinearLayout.LayoutParams(-2, -2).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
    } }

    // Debian's own log of jobs.
    private var allLinux = false
    private fun debian(jobs: List<GuestJob>): Unit = linux.fill(jobs.joinToString { it.id + it.result + Past.ago(it.ended) } + allLinux) {
        if (jobs.isEmpty()) return@fill
        val shown = jobs.take(if (allLinux) 60 else 4)
        addView(kit.section("Đã chạy trong Debian", kit.link("Xoá hết") { clear("Xoá sổ việc trong Debian?", "Những việc đã xong hoặc đã đứt sẽ mất cùng phần chúng đã in ra. Việc đang chạy và việc hẹn chạy lại vẫn còn.", "Đã xoá sổ việc trong Debian.") { guest(Guest.FORGET_JOBS); log.again() } }))
        plate {
            for (j in shown) put(kit.row(R.drawable.home_debian, j.title, j.result + (j.tools?.let { " · $it" } ?: ""), if (j.fine || j.state == "stopped") Look.PLAIN else Look.WAIT,
                kit.word(Past.ago(if (j.ended > 0) j.ended else j.created), 14.5f, kit.regular, Ink.DIM)) { inDebian(j) })
            if (jobs.size > shown.size || allLinux) put(kit.pill(if (allLinux) "Thu gọn" else "Xem cả ${jobs.size} việc") { allLinux = !allLinux; debian(jobs) }.apply { background = kit.touch(null, corner = 0) })
        }
    }
    private fun inDebian(j: GuestJob) { host.feel.play("press"); host.run("Đang đọc những gì đã in ra…", { guest(Guest.output(j.id)) }) { out ->
        host.sheet(j.title, j.result + (if (j.created > 0) " · bắt đầu " + Past.since(j.created) else "")) {
            put(kit.section("Lệnh")); put(mono(j.command))
            put(kit.section(if (j.running) "Đã in ra tới giờ" else "Đã in ra")); put(mono(out.trimEnd().takeLast(6000).ifEmpty { "Chưa in ra gì." }))
            put(kit.pills(*listOfNotNull(if (j.running) kit.pill("Dừng lại", ruby = true) { host.close(); host.run("Đang dừng…", { guest(Guest.stop(j.id)); log.again() }) { host.feel.play("off"); host.say("Đã dừng.") } } else null,
                if (j.running) kit.pill("Xem tiếp", main = true) { inDebian(j) } else null, if (out.isBlank()) null else kit.pill("Chép") { copied(j.title, out) },
                if (j.running) null else kit.pill("Xoá khỏi sổ") { host.close(); host.run("Đang xoá…", { guest(Guest.forget(j.id)); log.again() }) { host.feel.play("off"); host.say("Đã xoá “${j.title}” khỏi sổ.") } }).toTypedArray()), 16)
        }
    } }
    private fun mono(text: String) = kit.word(text, 13.5f, kit.regular).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true); background = kit.shape(Ink.WELL, 14); setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12)) }

    // Jobs the owner keeps.
    private fun saved(jobs: List<SavedJob>) = kept.fill(jobs.joinToString { it.id + it.name }) {
        if (jobs.isEmpty()) return@fill
        addView(kit.section("Đã lưu để chạy lại"))
        plate { for (j in jobs) put(kit.row(null, j.name, "${j.total} bước" + (j.app?.let { " trong " + LiveWork.app(c.applicationContext, it) } ?: ""), end = kit.pill("Chạy", main = true) { again(j) }, lead = kit.emblemView(JobLine(NativeCapabilities.objectOf("job_id" to j.id, "state" to "DONE", "total" to j.total, "next_step" to j.total)))) { opened(j) }) }
    }
    private fun again(j: SavedJob) { host.close(); host.feel.play("on"); host.run("Đang chạy “${j.name}”…", { ConnectionForegroundService.inTurn {
        val app = c.applicationContext
        j.opens?.let { (pkg, display) -> app.routeCommand(CommandRequest(null, "ui_open", NativeCapabilities.objectOf("package" to pkg, "display_id" to display).apply { if (display == null) remove("display_id") }, System.currentTimeMillis() + 15_000), MobileAccessibilityService.runtime) }
        JobLine(NativeJobEngine.get(app).handle(CommandRequest(null, "job_run", j.again(UUID.randomUUID().toString().replace("-", ""), "bạn"))).data ?: NativeCapabilities.objectOf("state" to "FAILED"))
    } }) { r ->         host.feel.play(if (r.finished) "done" else "need"); host.say(j.name + ": " + r.result.removeSuffix(" Do bạn gửi.").replaceFirstChar(Char::lowercase)) } }
    fun opened(id: String) { NativeJobEngine.get(c.applicationContext).saved.all().firstOrNull { it.id == id }?.let(::opened) }
    private fun opened(j: SavedJob) { host.feel.play("press"); host.sheet(j.name, "Lưu " + Past.since(j.at) + ". Chạy trên màn hình ẩn, trừ khi các bước dùng màn hình của bạn.") {
        plate { j.steps { LiveWork.app(c.applicationContext, it) }.forEachIndexed { i, step -> put(kit.row(null, step, lead = kit.word("${i + 1}", 16f, kit.bold, Ink.DIM).apply { gravity = android.view.Gravity.CENTER; background = kit.shape(Ink.WELL, 11) })) } }
        put(kit.pills(kit.pill("Chạy", main = true) { again(j) }, kit.pill("Đổi tên") { rename(j) }, kit.pill("Xoá") { host.sheet("Xoá “${j.name}”?", "Các bước đã lưu sẽ mất, muốn chạy lại phải nhờ AI làm lại từ đầu.") {
            put(kit.pills(kit.pill("Xoá", ruby = true) { host.close(); NativeJobEngine.get(c.applicationContext).saved.remove(j.id); host.feel.play("off"); host.say("Đã xoá “${j.name}”."); host.reread() }, kit.pill("Giữ lại") { host.close() }))
        } }), 16)
    } }
    private fun rename(j: SavedJob) = host.sheet("Đổi tên") {
        val field = kit.field("Tên").apply { setText(j.name); setSelection(text.length) }; put(field)
        put(kit.pills(kit.pill("Lưu", main = true) { val name = field.text.toString().trim(); if (name.isNotEmpty()) { host.close(); NativeJobEngine.get(c.applicationContext).saved.rename(j.id, name); host.feel.play("done"); host.reread() } }), 16)
    }
    private fun Since.dress() { textSize = 15f; typeface = kit.font(kit.bold); setTextColor(Ink.LIGHT); fontFeatureSettings = "tnum" }

    /** One thing at work: what, where from, how long, and for a job each step and the two things to do about it. */
    private fun work(d: Doing): View = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(kit.row(d.where.icon, d.title, d.about, Look.RUN, Since(c, d.since).apply { dress() }), LinearLayout.LayoutParams(-1, -2))
        d.job?.let { job ->
            addView(StepsBar(c).apply { show(job.total, job.done, true) }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = kit.dp(72); marginEnd = kit.dp(16); bottomMargin = kit.dp(14) })
            addView(kit.under(kit.pill("Dừng lại", ruby = true) { host.stop(job) }, kit.pill("Xem các bước") { host.steps(job) }))
        }
    }

    private fun rows() {
        val now = latest ?: return
        chips.removeAllViews()
        for ((label, value) in listOf("Tất cả" to null, "Xong" to true, "Không xong" to false)) chips.addView(kit.pill(label) { only = value; host.feel.play("tick"); rows() }.apply {
            textSize = 15f; if (only == value) { background = kit.touch(kit.sheen(Ink.PEARLS, 24), true); setTextColor(Ink.DARK) }; isSelected = only == value; stateDescription = if (only == value) "Đang chọn" else "Chưa chọn"
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(8) })
        val ids = now.jobs.map { it.id }.toSet(); val all = now.jobs.filter { !it.running } + older.filter { it.id !in ids && !it.running }
        val fit = all.filter { (sourceFilter == null || sourceFilter == Where.SCREEN) && (only == null || it.finished == only) && (query.isEmpty() || it.title.contains(query, true) || it.app.orEmpty().contains(query, true) || it.sender.orEmpty().contains(query, true) || it.id.startsWith(query, true)) }
        val rest = total - now.jobs.size - more
        // A short list is read, not searched.
        val many = all.size > 5 || query.isNotEmpty() || only != null; search.isVisible = many; chips.isVisible = many; wipe.isVisible = all.isNotEmpty()
        list.fill(fit.joinToString { it.id + it.state + Past.ago(it.updated) } + rest + only + query) {
            plate {
                if (fit.isEmpty()) put(kit.row(null, if (all.isEmpty()) "Chưa có tiến trình nào" else "Không có tiến trình nào khớp", if (all.isEmpty()) "Khi AI gửi một chuỗi thao tác, từng bước được ghi lại ở đây." else null))
                for (j in fit) put(kit.row(null, j.title, j.result, if (j.finished) Look.PLAIN else Look.WAIT, kit.word(Past.ago(j.updated), 14.5f, kit.regular, Ink.DIM), kit.emblemView(j)) { host.steps(j) })
            }
            if (rest > 0) put(kit.pill("Xem cũ hơn") { older() }, 12)
        }
    }
    /** Clearing a list asks once: what is gone cannot be read again. */
    private fun clear(title: String, about: String, done: String, work: () -> Unit) { host.feel.play("press"); host.sheet(title, about) {
        put(kit.pills(kit.pill("Xoá hết", ruby = true) { host.close(); host.run("Đang xoá…", work) { host.feel.play("off"); host.say(done); host.reread() } }, kit.pill("Giữ lại") { host.close() }))
    } }
    fun forgot(id: String) { if (older.any { it.id == id }) { older = older.filter { it.id != id }; more-- } }
    private fun older() {
        val from = (latest?.jobs?.size ?: 0) + more
        host.run("Đang đọc phần cũ hơn…", { quiet(c.applicationContext, "job_list", "offset" to from, "limit" to 30)?.rows("items").orEmpty().map { r -> JobLine(r, r.word("app").takeIf { it.isNotEmpty() }?.let { LiveWork.app(c.applicationContext, it) }) } }) { got ->
            more += maxOf(got.size, 1); older = older + got.filter { it.state != "UNREADABLE" }; rows()
        }
    }
    private companion object { const val SHOT = 720 }
}
