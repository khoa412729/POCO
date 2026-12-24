package com.mobilemcp.pro.home

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.Where
import com.mobilemcp.pro.service.isPackageFile

/** The files the AI and the owner pass to each other: in the app, in a folder of the phone, and in Debian. */
internal class FilesPage(host: Host) : PackagePage(host) {
    override val title = "Tệp"
    override fun line(now: Snapshot) = when (count) { null -> ""; 0 -> "Chưa có tệp nào"; else -> "$count tệp AI đọc được" }
    override val every = 1500L
    private var count: Int? = null; private var debianOn = false
    private data class Seen(val files: List<Pair<String, Long>>, val folder: String?)
    override fun read(app: Context): Any? = Seen(quiet(app, "file_list")?.rows("files").orEmpty().map { it.word("name") to it["size"].asLong }, SettingsPage.folder(app))

    private val quick = Slot(); private val list = Slot(); private val shared = Slot(); private val linux = Slot()
    override fun show(now: Snapshot, seen: Any?) {
        quick.fill("") {
            put(kit.plate().apply {
                put(kit.row(R.drawable.ic_search, "Đọc chữ trong ảnh", "Chọn ảnh trong máy, hoặc ở ứng dụng khác bấm Chia sẻ rồi chọn AI Connector") { host.feel.play("press"); host.pick(photo = true) { words(it) } })
                put(kit.row(R.drawable.ic_install, "Cài ứng dụng", "Từ tệp trong máy hoặc từ link tải") { installSheet() })
            }, 16)
        }
        val s = seen as? Seen; val s0 = now.state; debianOn = !s0.stopped && !s0.absent(Way.DEBIAN) && !s0.off(Way.DEBIAN) && !s0.starting(Way.DEBIAN)
        if (s != null) { count = s.files.size; list.fill(s) {
            addView(kit.section("Trong app"))
            plate {
                if (s.files.isEmpty()) put(kit.row(null, "Chưa có tệp nào", "Tệp AI tải về hoặc bạn chép vào nằm ở đây."))
                for ((name, size) in s.files) put(kit.row(if (isPackageFile(name)) R.drawable.ic_install else R.drawable.ic_file, name, Formatter.formatFileSize(c, size)) { details(name, size, s.folder) })
            }
        } }
        if (s != null) shared.fill(s.folder ?: "") {
            addView(kit.section("Thư mục chung"))
            plate {
                put(kit.row(R.drawable.ic_files, s.folder ?: "Chưa chọn thư mục", if (s.folder != null) "Tệp chép qua lại giữa app và thư mục này" else "Chọn một thư mục để chép tệp vào và ra khỏi app", if (s.folder != null) Look.GOOD else Look.WAIT))
                put(if (s.folder == null) kit.under(kit.pill("Chọn thư mục", main = true) { host.folder() }) else kit.under(kit.pill("Xem tệp", main = true) { bring(s.folder) }, kit.pill("Đổi thư mục") { host.folder() }))
            }
        }
        linux.fill("$debianOn${s0.absent(Way.DEBIAN)}${s0.mark(Way.DEBIAN)}") {
            if (s0.absent(Way.DEBIAN)) return@fill
            addView(kit.section("Debian"))
            plate {
                put(kit.row(R.drawable.home_debian, "Tệp trong Debian", if (debianOn) "Muốn chép vào Debian thì chạm một tệp ở mục Trong app" else "Debian đang tắt nên chưa chép được", if (debianOn) Look.GOOD else Look.OFF))
                if (debianOn) put(kit.under(kit.pill("Lấy tệp từ Debian", main = true) { host.feel.play("press"); inside("~/AI-Workspace", "~") }))
            }
        }
    }
    private fun mime(name: String) = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase()) ?: "application/octet-stream"
    private fun details(name: String, size: Long, folder: String?) = host.sheet(name, Formatter.formatFileSize(c, size)) {
        host.feel.play("press"); val mime = mime(name); val pack = isPackageFile(name)
        put(kit.plate().apply {
            if (pack) put(kit.row(R.drawable.ic_install, "Cài vào máy", "Xem tên và phiên bản trước khi cài") { host.close(); offer(name) })
            if (!pack && (mime.startsWith("image/") || mime == "application/octet-stream")) put(kit.row(R.drawable.ic_search, "Đọc chữ trong ảnh", "Hiện chữ để chép") { host.close(); host.run("Đang đọc chữ trong ảnh…", { cap("image_ocr", "name" to name).word("text") }) { found(it) } })
            if (debianOn) put(kit.row(R.drawable.home_debian, "Chép vào Debian", "Vào thư mục ${Guest.INBOX}") { host.close(); send(name) })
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
        put(kit.pills(kit.pill("Chép", main = true) { copied(title, value) }, kit.pill("Đóng") { host.close() }), 16)
    }

    /** The words in a picture that was picked, or shared from another app. */
    fun words(picture: Uri) = host.run("Đang đọc chữ trong ảnh…", {
        val seen = LiveWork.begin("Đọc chữ trong ảnh", Where.PHONE); var fine = false
        try { NativeCapabilities.get(c.applicationContext).wordsIn(picture).also { fine = true } } finally { LiveWork.end(seen, fine) }
    }) { found(it) }
    private fun found(words: String) { if (words.isBlank()) { host.feel.play("need"); host.say("Không thấy chữ nào trong ảnh này.") } else { host.feel.play("done"); text("Chữ trong ảnh", words) } }

    // The folder of the phone.
    private fun bring(folder: String) { host.feel.play("press"); host.run("Đang đọc thư mục chung…", { cap("tree_list").rows("children").filter { it.word("mime") != "vnd.android.document/directory" } }) { items ->
        if (items.isEmpty()) host.say("Thư mục chung chưa có tệp nào.") else host.sheet("Thư mục chung", folder) {
            put(kit.plate().apply { for (i in items.sortedBy { it.word("name").lowercase() }) { val name = i.word("name"); val size = i["size"]?.takeIf { it.isJsonPrimitive }?.asLong?.takeIf { it >= 0 }?.let { Formatter.formatFileSize(c, it) }
                put(kit.row(if (isPackageFile(name)) R.drawable.ic_install else R.drawable.ic_file, name, size) { outside(name, size, folder) }) } })
        }
    } }
    private fun outside(name: String, size: String?, folder: String) = host.sheet(name, size) {
        put(kit.plate().apply {
            put(kit.row(R.drawable.home_nav_tools, "Chép vào app", "Để AI đọc được") { host.close(); host.run("Đang chép $name…", { cap("tree_import", "source" to name, "name" to freeName(name, names())) }) { host.feel.play("done"); host.say("Đã chép vào app: ${it.word("name")}.") } })
            put(kit.row(R.drawable.ic_trash, "Xoá khỏi thư mục chung", "Hỏi lại một lần trước khi xoá") { host.sheet("Xoá tệp này khỏi máy?", "$name trong $folder. Xoá rồi không lấy lại được.") {
                put(kit.pills(kit.pill("Xoá tệp", ruby = true) { host.close(); host.run("Đang xoá…", { cap("tree_remove", "name" to name) }) { host.feel.play("off"); host.say("Đã xoá $name.") } }, kit.pill("Giữ lại") { host.close() }))
            } })
        })
    }

    // Debian.
    private fun send(name: String) = host.run("Đang chép $name vào Debian…", {
        val inbox = Guest.folder(guest(Guest.inbox)); val to = freeName(name, inbox.items.map { it.name }.toSet())
        move("put", NativeCapabilities.get(c.applicationContext).place(name).path, inbox.at(to)); to
    }) { host.feel.play("done"); host.say("Đã chép vào Debian: ${Guest.INBOX}/$it") }
    private fun inside(vararg path: String): Unit = host.run("Đang đọc thư mục trong Debian…", { Guest.folder(guest(Guest.look(*path))) }) { f ->
        host.sheet(if (f.path == "/") "Debian" else f.path.substringAfterLast('/'), f.path) {
            put(kit.plate().apply {
                f.parent?.let { up -> put(kit.row(R.drawable.ic_back, "Lên thư mục trên") { host.close(); inside(up) }) }
                if (f.items.isEmpty()) put(kit.row(null, "Thư mục này trống"))
                for (i in f.items.take(MOST)) put(if (i.dir) kit.row(R.drawable.ic_files, i.name) { host.close(); inside(f.at(i.name)) }
                    else kit.row(R.drawable.ic_file, i.name, Formatter.formatFileSize(c, i.size) + " · " + Past.ago(i.at)) { host.close(); fetch(f.at(i.name), i.name) })
            })
            if (f.items.size > MOST) put(kit.word("Còn ${f.items.size - MOST} mục nữa chưa hiện. Thư mục hiện trước, rồi tới tệp mới nhất.", 15f, kit.regular, Ink.SOFT), 12)
        }
    }
    private fun fetch(path: String, name: String) = host.run("Đang lấy $name từ Debian…", {
        val to = freeName(name, names()); move("get", NativeCapabilities.get(c.applicationContext).place(to).path, path); to
    }) { host.feel.play("done"); host.say("Đã lấy từ Debian vào app: $it") }
    private companion object { const val MOST = 200 }
}
