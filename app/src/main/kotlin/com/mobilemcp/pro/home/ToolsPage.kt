package com.mobilemcp.pro.home

import android.content.Context
import android.content.Intent
import com.google.gson.JsonObject
import com.mobilemcp.pro.ApkInstallerActivity
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.EmbeddedRdc
import com.mobilemcp.pro.service.PartState

/** What this phone lends the AI, and what the owner can do with each. */
internal class ToolsPage(host: Host) : Page(host) {
    override val title = "Công cụ"
    override fun line(now: Snapshot) = "Những thứ AI dùng trên máy này"
    override val every = 1400L
    private class Seen(val computing: JsonObject, val apps: Int, val fresh: Int, val files: Int)
    override fun read(app: Context): Any? = Seen(EmbeddedRdc.status(app), quiet(app, "apk_tracked")?.rows("sources")?.size ?: 0, AppsPage.pending(app, quiet(app, "apk_schedule_status")), quiet(app, "file_list")?.rows("files")?.size ?: 0)

    private val links = Slot(); private val top = Slot()

    override fun show(now: Snapshot, seen: Any?) {
        val s = now.state; val d = seen as? Seen; val status = d?.computing
        top.fill("${d?.apps}|${d?.fresh}|${d?.files}") {
            addView(kit.section("Ứng dụng và tệp"))
            plate {
                put(kit.row(R.drawable.ic_apps, "Ứng dụng và cập nhật", d?.let { if (it.fresh > 0) "${it.fresh} ứng dụng có bản mới" else if (it.apps == 0) "Chưa theo dõi ứng dụng nào" else "Đang theo dõi ${it.apps} ứng dụng" }, if ((d?.fresh ?: 0) > 0) Look.WAIT else Look.PLAIN) { open(Place.APPS) })
                put(kit.row(R.drawable.ic_files, "Tệp", d?.let { if (it.files == 0) "Chưa có tệp nào" else "${it.files} tệp AI đọc được" }) { open(Place.FILES) })
                put(kit.row(R.drawable.ic_install, "Cài từ tệp APK", "Chọn một tệp trong máy") { host.feel.play("press"); c.startActivity(Intent(c, ApkInstallerActivity::class.java)) })
            }
        }
        val vm = status?.getAsJsonObject("terminal"); val usable = vm?.yes("available") == true
        fun look(w: Way) = if (s.stopped || s.absent(w)) Look.OFF else if (s.off(w)) Look.WAIT else if (now.used(w)) Look.RUN else Look.GOOD
        fun about(w: Way) = if (s.stopped) "Đã ngắt" else if (s.off(w) || s.part(w).state == PartState.STARTING) s.why(w) else if (now.used(w)) "Đang chạy: " + (now.doing.firstOrNull { if (w == Way.REMOTE) it.afar else it.way == w }?.title ?: "") else "Sẵn sàng"
        val ready = s.part(Way.DEBIAN).state == PartState.READY; val here = status == null || status.yes("packaged"); val unlinked = s.part(Way.REMOTE).state == PartState.NEEDS_OWNER && !s.stopped
        links.fill(Way.values().joinToString { about(it) + look(it) + s.absent(it) } + "$usable|$ready|$here|$unlinked|${vm?.yes("resume")}|${status?.yes("enabled")}|${s.stopped}") {
            addView(kit.section("Kết nối"))
            plate {
                if (s.stopped) { put(kit.row(R.drawable.home_power, "Đã ngắt kết nối", "AI không vào được máy này nữa.", Look.OFF)); put(kit.under(kit.pill(Act.RECONNECT.label, main = true) { host.act(Act.RECONNECT) })) }
                if (here) {
                    put(kit.toggle(R.drawable.home_remote, "Từ xa", "Desktop Commander. " + about(Way.REMOTE).replace("Chưa liên kết Desktop Commander, nên", "Chưa liên kết, nên"), status?.yes("enabled") == true, look(Way.REMOTE)) { on ->
                        host.feel.play(if (on) "on" else "off"); host.run(if (on) "Đang bật đường từ xa…" else "Đang tắt đường từ xa…", { debian("action" to if (on) "start" else "stop") }) {}
                    })
                    if (unlinked) put(kit.under(kit.pill("Liên kết tài khoản", main = true) { link() }))
                }
                put(kit.row(R.drawable.home_adb, "ADB không dây", about(Way.ADB), look(Way.ADB)) { open(Place.WIRELESS) })
                put(kit.row(R.drawable.home_debian, "Debian", if (s.absent(Way.DEBIAN)) "Máy này chưa cài Debian" else about(Way.DEBIAN), look(Way.DEBIAN)))
                if (usable && !s.stopped) {
                    put(kit.under(*listOfNotNull(
                        kit.pill("Mở Terminal", main = ready) { host.act(Act.TERMINAL) },
                        if (ready) null else kit.pill("Khởi động", main = true) { host.act(Act.START_DEBIAN) },
                        if (s.absent(Way.DEBIAN)) null else kit.pill("Thử kết nối") { probe() }).toTypedArray()))
                    put(kit.toggle(null, "Debian tự chạy cùng app", if (vm!!.yes("resume")) "Bật" else "Tắt", vm.yes("resume")) { on -> host.feel.play("tick"); host.run(if (on) "Đang bật…" else "Đang tắt…", { debian("action" to "vm_resume", "enabled" to on) }) {} })
                }
            }
        }
    }
    private fun open(to: Place) { host.feel.play("press"); host.go(to) }
    /** The page to sign in on is made after the remote way starts, a few seconds later. */
    private fun link() { host.feel.play("press"); host.run("Đang lấy trang liên kết…", {
        var at = EmbeddedRdc.status(c.applicationContext)
        if (!at.yes("pairing_available")) { debian("action" to "start"); for (i in 1..50) { Thread.sleep(400); at = EmbeddedRdc.status(c.applicationContext); if (at.yes("pairing_available") || at.word("rdc_phase") == "connected") break } }
        if (at.yes("pairing_available")) debian("action" to "authorize"); at
    }) { if (it.word("rdc_phase") == "connected") host.say("Từ xa đã nối, không cần liên kết lại.") else if (!it.yes("pairing_available")) { host.feel.play("need"); host.say("Desktop Commander chưa gửi trang liên kết. Xem máy có mạng không rồi thử lại.") } } }
    private fun probe() = host.run("Đang thử kết nối Debian…", { debian("action" to "probe") }) { r ->
        val fine = r["exit_code"]?.takeIf { it.isJsonPrimitive }?.asInt == 0; host.feel.play(if (fine) "ring" else "need", 3)
        host.say(if (fine) "Debian trả lời bình thường." else "Debian chưa trả lời" + (r.word("error").ifEmpty { r.word("stderr") }.take(120).let { if (it.isEmpty()) "." else ": $it" }))
    }
}
