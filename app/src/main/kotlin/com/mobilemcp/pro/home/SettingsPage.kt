package com.mobilemcp.pro.home

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.provider.Settings
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.PartState
import com.mobilemcp.pro.service.RuntimeHealth

/** What Android lets this app do, how it sounds, and what it is. */
internal class SettingsPage(host: Host) : Page(host) {
    override val title = "Cài đặt"
    private val version = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()
    override fun line(now: Snapshot) = "Phiên bản $version"
    override val every = 1000L
    private data class Seen(val touch: Boolean, val listen: Boolean, val tell: Boolean, val folder: String?)
    override fun read(app: Context): Any? = Seen(RuntimeHealth.accessibilityEnabled(app), NativeCapabilities.accessGranted(app), app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(), folder(app))

    private val operating = Slot(); private val rights = Slot(); private val sound = Slot(); private val about = Slot()
    override fun show(now: Snapshot, seen: Any?) {
        operating.fill("operating") {
            addView(kit.section("Vận hành"))
            plate {
                put(kit.row(R.drawable.home_remote, "Kết nối và agent AI", "Quản lý Desktop Commander, PeerBridge, Remote Control và kiểm tra đăng nhập native") { host.go(Place.TOOLS) })
                put(kit.row(R.drawable.home_power, "Phạm vi ngắt", "Ngắt Desktop Commander riêng trong Công cụ; Ngắt tất cả dừng kết nối và tắt Debian; dừng từng việc trong Tiến trình.") { host.go(Place.TOOLS) })
            }
        }
        val s = seen as? Seen; val screen = now.state.part(Way.SCREEN)
        rights.fill("$s|${screen.state}") {
            addView(kit.section("Quyền Android"))
            plate {
                fun right(icon: Int, name: String, on: Boolean?, yes: String, no: String, open: () -> Unit) = put(kit.row(icon, name, when (on) { null -> ""; true -> yes; false -> no }, when (on) { null -> Look.PLAIN; true -> Look.GOOD; false -> Look.WAIT }) { host.feel.play("press"); open() })
                right(R.drawable.ic_touch, "Trợ năng", s?.touch, if (screen.state == PartState.STARTING) "Đã bật, đang chờ Android mở" else "Đã bật. AI đọc và chạm được màn hình", "Đang tắt. AI chưa chạm được màn hình") { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                right(R.drawable.ic_bell, "Đọc thông báo", s?.listen, "Đã bật. AI đọc và trả lời được thông báo", "Đang tắt. AI chưa đọc được thông báo") { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                right(R.drawable.ic_files, "Thư mục chung", s?.let { it.folder != null }, "Đang dùng ${s?.folder}", "Chưa chọn. AI chưa chép được tệp ra ngoài app") { host.folder() }
                right(R.drawable.ic_info, "Thông báo của app", s?.tell, "Đã bật. Tiến trình đang chạy hiện trên thanh thông báo", "Đang tắt. Rời app là không thấy tiến trình nào đang chạy") {
                    c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
                }
            }
        }
        val feel = host.feel
        sound.fill("${feel.sound}${feel.tone}${feel.ringing}") {
            addView(kit.section("Âm thanh")); plate { put(kit.row(if (feel.sound) R.drawable.home_sound else R.drawable.home_mute, "Tiếng trong app", if (feel.sound) "${feel.tone.label} · ${feel.ringing.label.lowercase()}" else "Đang tắt tiếng") { host.sounds() }) }
        }
        about.fill(version) {
            addView(kit.section("Về app"))
            plate {
                put(kit.row(R.drawable.ic_info, c.getString(R.string.app_name), "Phiên bản $version"))
                put(kit.row(R.drawable.ic_paper, "Giấy phép mã nguồn mở", "Các phần mềm app này dùng") { host.run("Đang mở…", { c.assets.open("notices/NOTICE.txt").bufferedReader().use { it.readText() } }) { text -> host.sheet("Giấy phép mã nguồn mở") { addView(kit.word(text, 14f, kit.regular, Ink.SOFT).apply { setTextIsSelectable(true) }) } } })
            }
        }
    }
    companion object {
        /** The folder the owner chose, by the name they know it by. */
        fun folder(app: Context): String? = NativeCapabilities.treeUri(app)?.let { DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifEmpty { "bộ nhớ trong" } }
    }
}
