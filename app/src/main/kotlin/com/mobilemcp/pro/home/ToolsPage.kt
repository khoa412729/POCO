package com.mobilemcp.pro.home

import android.content.Context
import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.EmbeddedRdc
import com.mobilemcp.pro.service.PartState

/** What this phone lends the AI, and what the owner can do with each. */
internal class ToolsPage(host: Host) : Page(host) {
    override val title = "Công cụ"
    override fun line(now: Snapshot) = "Kết nối, quyền, môi trường và agent AI"
    override val every = 1400L
    private class Seen(val computing: JsonObject, val files: Int, val helpers: Map<Helper, HelperSeen>?)
    private val helpers = Beside(6000L) { app -> heard(app, Guest.HELPERS)?.let(Guest::helpers) }; private var ready = false
    override fun read(app: Context): Any? = Seen(EmbeddedRdc.status(app), quiet(app, "file_list")?.rows("files")?.size ?: 0, if (ready) helpers.ask(app) else null)

    private val links = Slot(); private val top = Slot()

    override fun show(now: Snapshot, seen: Any?) {
        val s = now.state; val d = seen as? Seen; val status = d?.computing ?: now.computing
        top.fill("${d?.files}") {
            addView(kit.section("Tệp"))
            plate {
                put(kit.row(R.drawable.ic_files, "Xem và chép tệp", d?.let { if (it.files == 0) "Chưa có tệp nào" else "${it.files} tệp AI đọc được" }) { open(Place.FILES) })
            }
        }
        val vm = status?.getAsJsonObject("terminal"); val usable = vm?.yes("available") == true; val peer = PeerWords(status?.getAsJsonObject("peer_relay")); val nativeCodex = status?.getAsJsonObject("native_codex"); val nativeClaude = status?.getAsJsonObject("native_claude")
        fun look(w: Way) = if (s.stopped || s.absent(w)) Look.OFF else if (s.off(w)) Look.WAIT else if (now.used(w)) Look.RUN else Look.GOOD
        fun about(w: Way) = if (s.stopped) "Đã ngắt" else if (s.off(w) || s.part(w).state == PartState.STARTING) s.why(w) else if (now.used(w)) "Đang chạy: " + (now.doing.firstOrNull { if (w == Way.REMOTE) it.afar else it.way == w }?.title ?: "") else "Sẵn sàng"
        ready = s.part(Way.DEBIAN).state == PartState.READY; val here = status == null || status.yes("packaged"); val unlinked = s.part(Way.REMOTE).state == PartState.NEEDS_OWNER && !s.stopped
        links.fill(HarnessOverview.part(s.part("app_shell")) + HarnessOverview.part(s.part("permissions")) + Way.values().joinToString { about(it) + look(it) + s.absent(it) } + "$usable|$ready|$here|$unlinked|${vm?.yes("resume")}|${peer.on}${peer.words}|${status?.yes("enabled")}|${s.stopped}${s.stoppedWords}|${d?.helpers?.values?.joinToString { "${it.state}${it.since}" }}|${nativeCodex}|${nativeClaude}|${NativeAuthChecks.last("claude")}|${NativeAuthChecks.last("codex")}") {
            addView(kit.section("Kết nối"))
            plate {
                if (s.stopped) { put(kit.row(R.drawable.home_power, "Đã ngắt kết nối", s.stoppedWords, Look.OFF)); put(kit.under(kit.pill(Act.RECONNECT.label, main = true) { host.act(Act.RECONNECT) })) }
                if (here) {
                    put(kit.toggle(R.drawable.home_remote,  "Desktop Commander", "Kết nối từ xa. " + about(Way.REMOTE).replace("Chưa liên kết Desktop Commander, nên", "Chưa liên kết, nên"), status?.yes("enabled") == true, look(Way.REMOTE)) { on ->
                        host.feel.play(if (on) "on" else "off"); host.run(if (on) "Đang bật đường từ xa…" else "Đang tắt đường từ xa…", { debian("action" to if (on) "start" else "stop") }) {}
                    })
                    if (unlinked) put(kit.under(kit.pill("Liên kết tài khoản", main = true) { link() }))
                }
                if (!s.stopped && !s.absent(Way.DEBIAN)) put(kit.toggle(R.drawable.ic_net, "PeerBridge", peer.words, peer.on, peer.look) { on -> host.feel.play(if (on) "on" else "off"); host.run(if (on) "Đang bật PeerBridge…" else "Đang tắt PeerBridge…", { debian("action" to "peer_relay", "enabled" to on) }) {} })
            }
            addView(kit.section("Quyền điều khiển"))
            plate {
                put(kit.row(R.drawable.home_screen, "Trợ năng", about(Way.SCREEN), look(Way.SCREEN)) { host.act(Act.ACCESSIBILITY) })
                put(kit.row(R.drawable.home_adb, "ADB không dây", about(Way.ADB), look(Way.ADB)) { open(Place.WIRELESS) })
                put(kit.row(R.drawable.ic_info, "Shell Android", HarnessOverview.part(s.part("app_shell"))))
                put(kit.row(R.drawable.ic_files, "Quyền thông báo và tệp", HarnessOverview.part(s.part("permissions"))) { host.go(Place.SETTINGS) })
            }
            addView(kit.section("Môi trường thực thi"))
            plate {
                put(kit.row(R.drawable.home_remote, "Android native", "Agent chạy trực tiếp trong UID của ứng dụng; không cần Debian"))
                put(kit.row(R.drawable.home_debian, "Debian", if (s.absent(Way.DEBIAN)) "Máy này chưa cài Debian" else about(Way.DEBIAN), look(Way.DEBIAN)))
                if (usable && !s.stopped) {
                    put(kit.under(*listOfNotNull(
                        kit.pill("Mở Terminal", main = ready) { host.act(Act.TERMINAL) },
                        if (ready) null else kit.pill("Khởi động", main = true) { host.act(Act.START_DEBIAN) },
                        if (s.absent(Way.DEBIAN)) null else kit.pill("Thử kết nối") { probe() }).toTypedArray()))
                    put(kit.toggle(null, "Debian tự chạy cùng app", if (vm!!.yes("resume")) "Bật" else "Tắt", vm.yes("resume")) { on -> host.feel.play("tick"); host.run(if (on) "Đang bật…" else "Đang tắt…", { debian("action" to "vm_resume", "enabled" to on) }) {} })
                }
            }
            addView(kit.section("Agent AI"))
            plate {
                nativeAgent("codex", "Codex native Android", R.drawable.home_codex, nativeCodex)
                nativeAgent("claude", "Claude native Android", R.drawable.home_claude, nativeClaude)
                put(kit.row(R.drawable.ic_info, "Suy luận và hạn mức", "Dịch vụ AI trực tuyến; chưa biết hạn mức hiện tại nếu chưa kiểm tra. Không tự gọi model."))
            }
            addView(kit.section("Remote Control trong Debian"))
            plate {
                if (!ready) put(kit.row(R.drawable.home_debian, "Debian", "Chưa sẵn sàng; không suy diễn trạng thái các dịch vụ"))
                else if (d?.helpers == null) put(kit.row(R.drawable.ic_info, "Đang đọc trạng thái dịch vụ", "Chưa xác minh"))
                if (ready) d?.helpers?.forEach { (h, seen) -> if (seen.state != HelperHere.ABSENT) {
                    val on = seen.state == HelperHere.ON
                    put(kit.row(h.icon, "${h.label} trong Debian", seen.state.words + (if (on && seen.since > 0) (if (System.currentTimeMillis() - seen.since < 60_000) ", vừa bật xong" else " từ " + Past.ago(seen.since)) else ""), if (on) Look.GOOD else Look.WAIT))
                    put(kit.under(*listOfNotNull(kit.pill(if (seen.state == HelperHere.OFF) "Bật lên" else "Khởi động lại", main = !on) { revive(h, on) }, if (h == Helper.CODEX && on) kit.pill("Lấy mã ghép") { pair() } else null).toTypedArray()))
                } }

            }
        }
    }
    private fun android.widget.LinearLayout.nativeAgent(agent: String, title: String, icon: Int, info: JsonObject?) {
        val checked = NativeAuthChecks.last(agent)
        val installed = info?.yes("packaged") == true
        val version = info?.word("version").orEmpty()
        put(kit.row(icon, title, listOfNotNull(version.takeIf { it.isNotBlank() }, HarnessOverview.native(info, checked), "Suy luận/quota: chưa kiểm tra").joinToString(" · "),
            if (checked?.loggedIn == true) Look.GOOD else Look.PLAIN))
        if (installed) put(kit.under(kit.pill("Kiểm tra đăng nhập") {
            host.run("Đang kiểm tra đăng nhập…", { runCatching { EmbeddedRdc.nativeAuth(c.applicationContext, agent) }.getOrNull() }) { result ->
                NativeAuthChecks.record(agent, result); host.say(NativeAuthChecks.last(agent)!!.words); host.reread()
            }
        }, kit.pill("Cách đăng nhập / mở phiên") {
            val command = if (agent == "codex") "codex login --device-auth" else "claude auth login"
            host.sheet(title, "Dùng CLI native hiện có qua Desktop Commander. Không dùng thông tin đăng nhập Debian; lệnh đăng nhập chỉ chạy khi bạn cần.") {
                put(kit.word("node \"\$POCO\" " + command, 15f).apply { setTextIsSelectable(true) })
                put(kit.word("Mở phiên: node \"\$POCO\" " + agent, 15f).apply { setTextIsSelectable(true) })
            }
        }))
    }
    /** The ways in that do not go through this app. */
    private fun revive(h: Helper, on: Boolean) {
        val name = "${h.label} trong Debian"
        fun go() = host.run("Đang khởi động $name…", { guest(h.restart); Thread.sleep(2500); helpers.again(); Guest.helper(guest(h.look)) }) { r -> host.feel.play(if (r.state == HelperHere.ON) "ring" else "need", 3); host.say(name + ": " + r.state.words.replaceFirstChar(Char::lowercase) + ".") }
        if (!on) go() else { host.feel.play("press"); host.sheet("Khởi động lại $name?", "Phiên ${h.label} đang làm dở trong Debian sẽ bị ngắt. Chờ chút rồi mở lại trong ứng dụng ${h.app} là được.") {
            put(kit.pills(kit.pill("Khởi động lại", ruby = true) { host.close(); go() }, kit.pill("Để nguyên") { host.close() }))
        } }
    }
    /** For a phone or an account that is not linked yet. A linked one stays linked. */
    private fun pair() { host.feel.play("press"); host.run("Đang xin mã ghép…", { Guest.pairing(guest(Guest.PAIR_CODEX)) }) { (code, until) ->
        host.sheet("Mã ghép Codex", "Dùng được đến ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(until)}. Trong ứng dụng ChatGPT, mở Codex, chọn Kết nối máy tính, rồi Ghép nối thủ công và nhập mã này.") {
            put(kit.word(code, 34f, kit.bold, Ink.GOLD).apply { gravity = android.view.Gravity.CENTER; letterSpacing = .08f; setTextIsSelectable(true); background = kit.shape(Ink.WELL, 16); setPadding(kit.dp(16), kit.dp(20), kit.dp(16), kit.dp(20)) })
            put(kit.pills(kit.pill("Chép mã", main = true) { copied("Mã ghép Codex", code) }, kit.pill("Đóng") { host.close() }), 16)
        }
    } }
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
