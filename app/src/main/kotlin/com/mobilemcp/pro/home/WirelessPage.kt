package com.mobilemcp.pro.home

import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.AdbPairingNotificationService
import com.mobilemcp.pro.service.Connectivity
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.PartState
import com.mobilemcp.pro.service.Where
import com.mobilemcp.pro.service.WirelessAdb

/** The connection that lets the AI run shell commands: whether it is up, and the few things that bring it up. */
internal class WirelessPage(host: Host) : Page(host) {
    override val title = "ADB không dây"
    override fun line(now: Snapshot) = if (now.state.part(Way.ADB).state == PartState.READY) "Đã nối" else "Chưa nối"
    override fun read(app: Context): Any? = Connectivity.status(app)

    private val prefs = c.getSharedPreferences("wireless_adb_ui", Context.MODE_PRIVATE)
    private val state = Slot(); private val first = Slot(); private var byHand = false
    private val pairAt = kit.field("Địa chỉ ghép, ví dụ 192.168.1.5:37000", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    private val pin = kit.field("Mã 6 số Android đang hiện", InputType.TYPE_CLASS_NUMBER)
    private val linkAt = kit.field("Địa chỉ kết nối", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).apply { setText(prefs.getString("connection_endpoint", "")) }

    override fun show(now: Snapshot, seen: Any?) {
        val s = seen as? JsonObject; val part = now.state.part(Way.ADB); val up = part.state == PartState.READY; val auto = s?.yes("autonomous") == true
        state.fill("$up|${part.state}|${part.code}|$auto|${now.state.stopped}|${s?.yes("wireless_debugging")}|${s?.yes("write_secure_settings")}") {
            addView(kit.section("Kết nối"))
            plate {
                put(kit.row(R.drawable.home_adb, if (up) "Đã nối" else if (part.state == PartState.STARTING) "Đang nối" else "Chưa nối", if (up) "AI chạy được lệnh shell trên máy này." else now.state.why(Way.ADB), if (up) Look.GOOD else if (part.state == PartState.STARTING) Look.RUN else Look.WAIT))
                put(if (up) kit.under(kit.pill("Thử lệnh") { probe() }, kit.pill("Ngắt ADB") { work("Đang ngắt ADB…") { WirelessAdb.disconnect(c.applicationContext) } })
                    else kit.under(kit.pill("Nối lại", main = part.code != "ADB_CONNECT_REQUIRED") { restore() }, kit.pill("Mở cài đặt Android") { developer() }))
                put(kit.toggle(null, "Tự nối lại", when { !auto -> "Tắt"; s?.yes("write_secure_settings") == true -> "Bật. Nối lại khi máy khởi động hoặc có Wi-Fi"; else -> "Bật, nhưng Android chưa cho app tự bật Gỡ lỗi không dây" }, auto) { on ->
                    host.feel.play("tick"); host.run(if (on) "Đang bật…" else "Đang tắt…", { Connectivity.configure(c.applicationContext, on) }) {}
                })
            }
        }
        first.fill("$byHand|$up") {
            addView(kit.section(if (up) "Ghép lại" else "Ghép lần đầu"))
            plate {
                put(kit.row(R.drawable.ic_bell, "Ghép bằng thông báo", (if (up) "Chỉ cần khi Android đã quên app này. " else "") + "Trong Gỡ lỗi không dây, chọn Ghép nối thiết bị bằng mã ghép nối, rồi nhập 6 số vào thông báo của app."))
                put(kit.under(kit.pill(if (up) "Ghép lại" else "Bắt đầu ghép", main = !up) { notice() }, kit.pill(if (byHand) "Ẩn nhập tay" else "Nhập tay") { byHand = !byHand; host.feel.play("tick"); show(now, seen) }))
            }
            if (byHand) {
                addView(kit.section("Ghép bằng địa chỉ")); put(kit.word("Android hiện địa chỉ và mã này trong hộp Ghép nối thiết bị.", 15f, kit.regular, Ink.SOFT))
                for (v in listOf(pairAt, pin, linkAt)) (v.parent as? android.view.ViewGroup)?.removeView(v)
                put(pairAt, 10); put(pin, 10)
                put(kit.pills(kit.pill("Ghép", main = true) { pair() }, kit.pill("Dán địa chỉ") { paste(pairAt) }), 10)
                addView(kit.section("Nối bằng địa chỉ")); put(kit.word("Dùng địa chỉ ở màn hình Gỡ lỗi không dây. Để trống thì app tự tìm.", 15f, kit.regular, Ink.SOFT))
                put(linkAt, 10); put(kit.pills(kit.pill("Nối", main = true) { link() }, kit.pill("Dán địa chỉ") { paste(linkAt) }), 10)
            }
        }
    }
    private fun developer() { host.feel.play("press"); c.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
    private fun paste(field: EditText) { c.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(c)?.let { field.setText(it) } }
    private fun endpoint(field: EditText): Pair<String, Int>? = runCatching { WirelessAdb.parseEndpoint(field.text.toString()) }.getOrElse { host.feel.play("need"); host.say("Địa chỉ chưa đúng. Ví dụ: 192.168.1.5:37000"); null }
    private fun notice() {
        host.feel.play("press")
        if (!c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) { c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)); return }
        c.startForegroundService(Intent(c, AdbPairingNotificationService::class.java).setAction(AdbPairingNotificationService.START)); developer()
    }
    /** What ADB answered, in words. */
    private fun told(r: JsonObject) = when {
        r.yes("connected") -> "ADB đã nối."
        r["paired"]?.isJsonPrimitive == true -> if (r.yes("paired")) "Đã ghép xong. Bấm Nối lại để dùng." else "Chưa ghép được. Mở hộp ghép mới trên Android rồi nhập lại mã."
        "PairingRequired" in r.word("last_error") -> "Cần ghép ADB trước."
        "Discovery" in r.word("last_error") -> "Không tìm thấy ADB. Kiểm tra Wi-Fi và Gỡ lỗi không dây."
        r.word("last_error").isNotEmpty() -> "ADB chưa nối: " + r.word("last_error").take(120)
        else -> "ADB đã ngắt."
    }
    private fun work(waiting: String, what: () -> JsonObject) {
        host.feel.play("press")
        host.run(waiting, { val seen = LiveWork.begin(waiting.trimEnd('…').removePrefix("Đang ").replaceFirstChar(Char::uppercase), Where.NETWORK); var fine = false; try { what().also { fine = it.word("last_error").isEmpty() } } finally { LiveWork.end(seen, fine) } }) { host.say(told(it)) }
    }
    private fun pair() { val at = endpoint(pairAt) ?: return; val code = pin.text.toString().trim(); if (code.isEmpty()) { host.say("Nhập mã 6 số Android đang hiện."); return }; work("Đang ghép với Android…") { WirelessAdb.pair(c.applicationContext, at.second, code, at.first) } }
    private fun link() {
        val raw = linkAt.text.toString().trim(); val at = if (raw.isEmpty()) null else endpoint(linkAt) ?: return
        prefs.edit().putString("connection_endpoint", raw).apply(); work("Đang nối ADB…") { WirelessAdb.connect(c.applicationContext, at?.second, at?.first ?: "127.0.0.1") }
    }
    private fun restore() {
        host.feel.play("press")
        host.run("Đang nối lại ADB…", {
            val app = c.applicationContext; val seen = LiveWork.begin("Nối lại ADB", Where.NETWORK); var fine = false
            try {
                val r = Connectivity.handle(app, JsonObject().apply { addProperty("action", "restore") })
                // Without automatic reconnection the owner's press still means: connect now.
                val up = r.yes("native_adb") || (r.yes("wifi") && r.yes("wireless_debugging") && WirelessAdb.connect(app, null).yes("connected")); fine = up
                when {
                    up -> "ADB đã nối."; !r.yes("wifi") -> "Chưa có Wi-Fi."; r.word("last_restore") == "denied" -> "Android chưa cho phép. Bật Gỡ lỗi không dây trong Cài đặt."
                    !r.yes("wireless_debugging") && !r.yes("autonomous") -> "Gỡ lỗi không dây đang tắt. Bấm Mở cài đặt Android để bật."
                    else -> "Đang tìm ADB. Trạng thái ở trên tự đổi khi nối xong."
                }
            } finally { LiveWork.end(seen, fine) }
        }) { host.say(it) }
    }
    private fun probe() = host.run("Đang thử một lệnh…", { cap("embedded_shell_probe") }) { r ->
        val fine = r.yes("outcome_verified"); host.feel.play(if (fine) "ring" else "need", 2); host.say(if (fine) "Lệnh chạy và trả lời đúng." else "Lệnh chưa trả lời. Kiểm tra Wi-Fi và Gỡ lỗi không dây.")
    }
}
