package com.mobilemcp.pro.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import com.google.gson.JsonObject
import com.mobilemcp.pro.R

/** The files the AI and the owner pass to each other. */
internal class FilesPage(host: Host) : Page(host) {
    override val title = "Tệp"
    override fun line(now: Snapshot) = when (count) { null -> ""; 0 -> "Chưa có tệp nào"; else -> "$count tệp AI đọc được" }
    override val every = 1500L
    private var count: Int? = null
    private data class Seen(val files: List<Pair<String, Long>>, val folder: String?)
    override fun read(app: Context): Any? = Seen(quiet(app, "file_list")?.rows("files").orEmpty().map { it.word("name") to it["size"].asLong }, SettingsPage.folder(app))

    private val shared = Slot(); private val list = Slot()
    override fun show(now: Snapshot, seen: Any?) {
        val s = seen as? Seen ?: return; count = s.files.size
        shared.fill(s.folder ?: "") {
            addView(kit.section("Thư mục chung"))
            plate {
                put(kit.row(R.drawable.ic_files, s.folder ?: "Chưa chọn thư mục", if (s.folder != null) "Tệp chép qua lại giữa app và thư mục này" else "Chọn một thư mục để chép tệp vào và ra khỏi app", if (s.folder != null) Look.GOOD else Look.WAIT))
                put(if (s.folder == null) kit.under(kit.pill("Chọn thư mục", main = true) { host.folder() }) else kit.under(kit.pill("Chép tệp vào app", main = true) { bring() }, kit.pill("Đổi thư mục") { host.folder() }))
            }
        }
        list.fill(s) {
            addView(kit.section("Trong app"))
            plate {
                if (s.files.isEmpty()) put(kit.row(null, "Chưa có tệp nào", "Tệp AI tải về hoặc bạn chép vào nằm ở đây."))
                for ((name, size) in s.files) put(kit.row(if (name.endsWith(".apk", true)) R.drawable.ic_install else R.drawable.ic_file, name, Formatter.formatFileSize(c, size)) { details(name, size, s.folder) })
            }
        }
    }
    private fun mime(name: String) = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase()) ?: "application/octet-stream"
    private fun details(name: String, size: Long, folder: String?) = host.sheet(name, Formatter.formatFileSize(c, size)) {
        host.feel.play("press"); val mime = mime(name)
        put(kit.plate().apply {
            if (mime.startsWith("image/") || mime == "application/octet-stream") put(kit.row(R.drawable.ic_search, "Đọc chữ trong ảnh", "Hiện chữ để chép") { host.close(); host.run("Đang đọc chữ trong ảnh…", { cap("image_ocr", "name" to name).word("text") }) { text(name, it.ifBlank { "Không thấy chữ nào trong ảnh này." }) } })
            if (name.endsWith(".apk", true)) put(kit.row(R.drawable.ic_info, "Xem gói cài", "Tên ứng dụng và phiên bản") { host.close(); host.run("Đang đọc gói cài…", { cap("apk_inspect", "name" to name) }) { apk(name, it) } })
            if (folder != null) put(kit.row(R.drawable.ic_files, "Chép ra thư mục chung", folder) { host.close(); host.run("Đang chép ra $folder…", { cap("tree_export", "name" to name, "destination" to name, "mime" to mime) }) { r -> host.feel.play("done"); host.say(if (r.yes("verified")) "Đã chép và kiểm tra khớp." else "Đã chép ra $folder.") } })
            put(kit.row(R.drawable.ic_share, "Gửi sang ứng dụng khác", "Mở hộp chia sẻ của Android") { host.close(); host.run("Đang mở hộp chia sẻ…", { cap("file_share", "name" to name, "sha256" to cap("file_info", "name" to name).word("sha256"), "mime" to mime) }) {} })
            put(kit.row(R.drawable.ic_check, "Kiểm mã SHA-256", "So tệp này với bản gốc") { host.close(); host.run("Đang tính mã…", { cap("file_info", "name" to name).word("sha256") }) { text(name, it) } })
            put(kit.row(R.drawable.ic_trash, "Xoá khỏi app", "Hỏi lại một lần trước khi xoá") { remove(name) })
        })
    }
    private fun remove(name: String) = host.sheet("Xoá tệp này khỏi app?", "$name. Bản đã chép ra thư mục chung vẫn còn.") {
        put(kit.pills(kit.pill("Xoá tệp", ruby = true) { host.close(); host.run("Đang xoá…", { cap("file_remove", "name" to name) }) { host.feel.play("off"); host.say("Đã xoá $name.") } }, kit.pill("Giữ lại") { host.close() }))
    }
    private fun text(title: String, value: String) = host.sheet(title) {
        put(kit.word(value, 16f).apply { setTextIsSelectable(true); setLineSpacing(kit.px(3), 1f) })
        put(kit.pills(kit.pill("Chép", main = true) { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, value)); host.close(); host.say("Đã chép.") }, kit.pill("Đóng") { host.close() }), 16)
    }
    private fun apk(name: String, r: JsonObject) = host.sheet(name) {
        put(kit.plate().apply {
            put(kit.row(null, r.word("package"), "Bản ${r.word("version_name")} (${r.word("version_code")})"))
            put(kit.row(null, when (r.word("state")) { "UPDATE_AVAILABLE" -> "Mới hơn bản trong máy"; "SAME_VERSION" -> "Trùng bản trong máy"; "NOT_VISIBLE_OR_NOT_INSTALLED" -> "Chưa cài trong máy"; else -> "Cũ hơn bản trong máy" }))
        })
    }
    private fun bring() { host.feel.play("press"); host.run("Đang đọc thư mục chung…", { cap("tree_list").rows("children").filter { it.word("mime") != "vnd.android.document/directory" } }) { items ->
        if (items.isEmpty()) host.say("Thư mục chung chưa có tệp nào.") else host.sheet("Chọn tệp chép vào app") {
            put(kit.plate().apply { for (i in items) { val name = i.word("name"); put(kit.row(R.drawable.ic_file, name, i["size"]?.takeIf { it.isJsonPrimitive }?.asLong?.let { Formatter.formatFileSize(c, it) }) {
                host.close(); host.run("Đang chép $name…", { cap("tree_import", "source" to name, "name" to name) }) { host.feel.play("done"); host.say("Đã chép $name vào app.") }
            }) } })
        }
    } }
}
