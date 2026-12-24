package com.mobilemcp.pro.home

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.LifecycleSchedule
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.PartState

/** Everything at work on this phone, then everything that was. */
internal class JobsPage(host: Host) : Page(host) {
    override val title = "Tiến trình"
    override fun line(now: Snapshot) = when (now.doing.size) { 0 -> "Không có gì đang chạy"; 1 -> "Một tiến trình đang chạy"; else -> "${now.doing.size} tiến trình đang chạy cùng lúc" }

    private val live = Slot(); private val behind = Slot(); private val over = Slot()
    private var query = ""; private var only: Boolean? = null; private var more = 0; private var older: List<JobLine> = emptyList(); private var total = 0
    private var latest: Snapshot? = null; private var wide = false
    private val search = kit.field("Tìm theo tên hoặc ứng dụng").apply { doAfterTextChanged { query = it.toString().trim(); rows() } }
    private val chips = LinearLayout(c); private val head = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val list = Slot().also {
        body.addView(head, body.childCount - 1)
        head.addView(kit.section("Tiến trình nhiều bước")); head.put(search); head.put(chips, 10); head.addView(kit.gap(10))
    }
    /** When apps are next looked at for updates: the one thing here that runs by the clock. */
    override fun read(app: Context): Any? = runCatching { LifecycleSchedule.status(app).let { s -> if (s.yes("periodic")) s["interval_ms"].asLong else 0L } }.getOrDefault(0L)

    override fun show(now: Snapshot, seen: Any?) {
        latest = now; total = now.total
        live.fill(now.doing.joinToString { it.title + it.about + it.since + it.job?.done } + now.state.stopped) {
            addView(kit.section("Đang chạy"))
            plate {
                if (now.state.stopped) { put(kit.row(R.drawable.home_power, "Đã ngắt kết nối", "AI không vào được máy này nữa.", Look.OFF)); put(kit.under(kit.pill(Act.RECONNECT.label, main = true) { host.act(Act.RECONNECT) })) }
                else if (now.doing.isEmpty()) put(kit.row(R.drawable.ic_check, "Không có gì đang chạy", "AI làm gì trên máy này sẽ hiện ở đây ngay lúc đó."))
                for (d in now.doing) put(work(d))
            }
        }
        val every = seen as? Long ?: 0L; val s = now.state
        behind.fill(Way.values().joinToString { s.word(it, now.used(it)) + s.why(it) } + every + now.waiting.joinToString { it.title + it.since }) {
            if (now.waiting.isNotEmpty() || every > 0) {
                addView(kit.section("Chờ sẵn trong nền"))
                plate {
                    for (d in now.waiting) put(kit.row(d.where.icon, d.title, "Đang mở trong Debian, chưa chạy lệnh nào", Look.GOOD, Since(c, d.since).apply { dress() }))
                    if (every > 0) put(kit.row(R.drawable.ic_apps, "Tìm bản cập nhật ứng dụng", "Tự chạy mỗi ${JobLine.period(every)}", Look.GOOD) { host.feel.play("press"); host.go(Place.APPS) })
                }
            }
            if (s.stopped) return@fill
            addView(kit.section("Đường vào máy"))
            plate {
                for (w in Way.values()) {
                    val bad = s.off(w); val p = s.part(w)
                    put(kit.row(w.icon, HomeState.NAMES.getValue(w), if (s.absent(w)) "Chưa cài" else if (bad) s.why(w) else if (p.state == PartState.STARTING) "Đang nối" else s.works(w), if (bad) Look.WAIT else if (s.absent(w)) Look.OFF else if (now.used(w)) Look.RUN else Look.GOOD,
                        if (bad || s.absent(w)) null else kit.word(s.word(w, now.used(w)), 15f, kit.medium, if (now.used(w)) Ink.GOLD else Ink.SOFT), click = if (bad) ({ host.act(s.way(w).first!!) }) else null))
                }
            }
        }
        val quick = now.past.filter { it.job == null }
        over.fill(quick.take(if (wide) 40 else 5).joinToString { it.title + it.result + Past.ago(it.at) } + wide + quick.size) {
            if (quick.isEmpty()) return@fill
            addView(kit.section("Lệnh vừa chạy"))
            plate {
                for (p in quick.take(if (wide) 40 else 5)) put(kit.row(p.where.icon, p.title, p.result, if (p.fine) Look.PLAIN else Look.WAIT, kit.word(Past.ago(p.at), 14.5f, kit.regular, Ink.DIM)))
                if (quick.size > 5) put(kit.pill(if (wide) "Thu gọn" else "Xem cả ${quick.size} lệnh") { wide = !wide; latest?.let { show(it, seen) } }.apply { background = kit.touch(null, corner = 0) })
            }
        }
        rows()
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
        val fit = all.filter { (only == null || it.finished == only) && (query.isEmpty() || it.title.contains(query, true) || it.app.orEmpty().contains(query, true) || it.sender.orEmpty().contains(query, true) || it.id.startsWith(query, true)) }
        val rest = total - now.jobs.size - more
        // A short list is read, not searched.
        val many = all.size > 5 || query.isNotEmpty() || only != null; search.isVisible = many; chips.isVisible = many
        list.fill(fit.joinToString { it.id + it.state + Past.ago(it.updated) } + rest + only + query) {
            plate {
                if (fit.isEmpty()) put(kit.row(null, if (all.isEmpty()) "Chưa có tiến trình nào" else "Không có tiến trình nào khớp", if (all.isEmpty()) "Khi AI gửi một chuỗi thao tác, từng bước được ghi lại ở đây." else null))
                for (j in fit) put(kit.row(null, j.title, j.result, if (j.finished) Look.PLAIN else Look.WAIT, kit.word(Past.ago(j.updated), 14.5f, kit.regular, Ink.DIM), kit.emblemView(j)) { host.steps(j) })
            }
            if (rest > 0) put(kit.pill("Xem cũ hơn") { older() }, 12)
        }
    }
    private fun older() {
        val from = (latest?.jobs?.size ?: 0) + more
        host.run("Đang đọc phần cũ hơn…", { quiet(c.applicationContext, "job_list", "offset" to from, "limit" to 30)?.rows("items").orEmpty().map { r -> JobLine(r, r.word("app").takeIf { it.isNotEmpty() }?.let { LiveWork.app(c.applicationContext, it) }) } }) { got ->
            more += maxOf(got.size, 1); older = older + got.filter { it.state != "UNREADABLE" }; rows()
        }
    }
}
