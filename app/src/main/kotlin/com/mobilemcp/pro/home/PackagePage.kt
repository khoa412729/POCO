package com.mobilemcp.pro.home

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.isPackageFile
import com.mobilemcp.pro.service.packageName

/** What the pages about files and apps share: a look into a package, installing it, and Android's answer. */
internal abstract class PackagePage(host: Host) : Page(host) {
    protected fun names(): Set<String> = cap("file_list").rows("files").map { it.word("name") }.toSet()

    protected fun installSheet() = host.sheet("Cài ứng dụng", "Nhận tệp APK, và gói nhiều phần APKS hoặc XAPK.") {
        host.feel.play("press")
        put(kit.plate().apply {
            put(kit.row(R.drawable.ic_file, "Chọn tệp trong máy", "Ví dụ trong thư mục Tải xuống") { host.close(); fromPhone() })
            put(kit.row(R.drawable.ic_net, "Tải từ link", "Dán link tới tệp cài") { fromLink() })
        })
    }
    private fun fromPhone() = host.pick(photo = false) { uri ->
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().replace('/', '_')
        if (!isPackageFile(name)) host.say("Tệp này không phải gói cài. Hãy chọn tệp APK, APKS hoặc XAPK.")
        else host.run("Đang đọc $name…", { NativeCapabilities.get(c.applicationContext).take(uri, name).name }) { offer(it) }
    }
    private fun fromLink() = host.sheet("Tải từ link", "Link phải dẫn thẳng tới tệp cài. Trang giới thiệu ứng dụng thì thêm ở mục Ứng dụng.") {
        val field = kit.field("https://…", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI); put(field)
        put(kit.pills(kit.pill("Tải về", main = true) {
            val typed = field.text.toString().trim(); if (typed.isEmpty()) return@pill
            val link = if ("://" in typed) typed else "https://$typed"
            host.close(); host.run("Đang tải gói cài…", { freeName(packageName(link), names()).also { cap("apk_download", "url" to link, "name" to it) } }) { offer(it) }
        }), 16)
    }

    /** What the package installs, next to what the phone has. [passing] is a file the app fetched for this alone: it goes once Android has it. */
    protected fun offer(name: String, passing: Boolean = false) = host.run("Đang đọc gói cài…", { cap("apk_inspect", "name" to name) }) { r -> look(name, r, passing) }
    private fun look(name: String, r: JsonObject, passing: Boolean) {
        val pkg = r.word("package"); val label = r.word("label").ifEmpty { pkg.ifEmpty { name } }; val have = r.word("installed_version_name"); val older = r.word("state") == "OLDER_VERSION"; val parts = r["parts"]?.asInt ?: 1
        if (r.word("state") == "BASE_SELECTION_REQUIRED") { host.feel.play("need"); host.say("Không rõ phần nào trong gói này là ứng dụng chính, nên app chưa cài được."); return }
        host.sheet(label, "Bản ${r.word("version_name")} (${r.word("version_code")})") {
            put(kit.plate().apply {
                put(kit.row(null, when (r.word("state")) { "UPDATE_AVAILABLE" -> "Mới hơn bản trong máy"; "SAME_VERSION" -> "Trùng bản trong máy"; "OLDER_VERSION" -> "Cũ hơn bản trong máy"; else -> "Chưa cài trong máy" }, if (have.isEmpty()) null else "Đang dùng $have"))
                put(kit.row(null, "Tên gói", pkg))
                if (parts > 1) put(kit.row(null, "Gói gồm $parts phần", "App tự chọn những phần hợp với máy này"))
                if ((r["data_files"]?.asInt ?: 0) > 0) put(kit.row(null, "Có dữ liệu đi kèm", "App chưa chép được phần này. Ứng dụng có thể phải tự tải lại", Look.WAIT))
            })
            if (older) {
                put(kit.word("Android không cho cài đè bản cũ lên bản mới. Muốn dùng bản này thì phải gỡ ứng dụng trước, và dữ liệu của ứng dụng sẽ mất theo.", 15.5f, kit.regular, Ink.GOLD), 14)
                put(kit.pills(kit.pill("Mở trang gỡ ứng dụng", main = true) { host.close(); c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }, kit.pill("Đóng") { host.close() }), 16)
            } else put(kit.pills(kit.pill(if (r.word("state") == "SAME_VERSION") "Cài lại" else "Cài vào máy", main = true) { install(name, pkg, label, passing) }, kit.pill("Để sau") { host.close(); if (passing) kotlin.concurrent.thread { quiet(c.applicationContext, "file_remove", "name" to name) } }), 16)
        }
    }
    protected fun install(name: String, pkg: String, label: String, passing: Boolean) { host.close(); host.feel.play("press"); host.run("Đang cài $label…", {
        val args = arrayOf<Pair<String, Any?>>("name" to name, "sha256" to cap("file_info", "name" to name).word("sha256"), "package" to pkg)
        val sent = if (name.endsWith(".apk", true)) report("apk_install", *args) else report("apk_install_archive", *args)
        for (part in sent.rows("files")) if (!part.yes("reused")) quiet(c.applicationContext, "file_remove", "name" to part.word("name"))
        settle(sent).also { if (passing && it.word("install_state") in setOf("SUCCESS", "PENDING_USER_ACTION")) quiet(c.applicationContext, "file_remove", "name" to name) }
    }) { ended(label, it) } }

    /** Follows one install until Android says how it went. Where Android wants the owner's word, its own question opens at once. */
    protected fun settle(sent: JsonObject): JsonObject {
        val id = sent["session_id"]?.takeIf { it.isJsonPrimitive }?.asInt ?: return sent; var now = sent; val until = System.currentTimeMillis() + 90_000
        while (now.word("install_state") in setOf("COMMITTED", "PENDING_USER_ACTION") && System.currentTimeMillis() < until) {
            if (now.word("install_state") == "PENDING_USER_ACTION" && now.yes("confirmation_available")) { report("apk_open_confirmation", "session_id" to id); return now }
            Thread.sleep(300); now = quiet(c.applicationContext, "apk_status", "session_id" to id) ?: return now
        }
        return now
    }
    protected fun ended(name: String, r: JsonObject) {
        val state = r.word("install_state"); val why = r.word("message"); host.feel.play(if (state == "SUCCESS") "done" else "need")
        if (state == "FAILED" && "permission required" in why) host.sheet("Cần bạn cho phép", "Android chưa cho AI Connector cài ứng dụng. Bật công tắc ở trang vừa mở rồi cài lại.") {
            put(kit.pills(kit.pill("Mở cài đặt", main = true) { host.close(); c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))) }, kit.pill("Để sau") { host.close() }))
        } else host.say(name + ": " + when (state) { "FAILED" -> installWhy(why).replaceFirstChar(Char::lowercase); "PENDING_USER_ACTION" -> "Android đang hỏi bạn có cho cài không."; else -> installed(state, false).replaceFirstChar(Char::lowercase) + "." })
    }
    protected fun installed(state: String, ask: Boolean) = when (state) {
        "SUCCESS" -> "Đã cài xong"; "COMMITTED" -> "Đã gửi cho Android"; "PENDING_USER_ACTION" -> if (ask) "Chờ bạn xác nhận" else "Android đã hỏi, chưa được xác nhận"; "FAILED" -> "Cài không được"; "CANCELLED" -> "Đã huỷ"; else -> "Chưa rõ kết quả"
    }
}
