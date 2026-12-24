package com.mobilemcp.pro.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.google.gson.JsonObject

/** What a page does with a package file: a look into it, installing it, and Android's answer. */
internal abstract class PackagePage(host: Host) : Page(host) {
    protected fun names(): Set<String> = cap("file_list").rows("files").map { it.word("name") }.toSet()

    /** What the package installs, next to what the phone has. */
    protected fun offer(name: String) = host.run("Đang đọc gói cài…", { cap("apk_inspect", "name" to name) }) { r -> look(name, r) }
    private fun look(name: String, r: JsonObject) {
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
            } else put(kit.pills(kit.pill(if (r.word("state") == "SAME_VERSION") "Cài lại" else "Cài vào máy", main = true) { install(name, pkg, label) }, kit.pill("Để sau") { host.close() }), 16)
        }
    }
    private fun install(name: String, pkg: String, label: String) { host.close(); host.feel.play("press"); host.run("Đang cài $label…", {
        val args = arrayOf<Pair<String, Any?>>("name" to name, "sha256" to cap("file_info", "name" to name).word("sha256"), "package" to pkg)
        val sent = if (name.endsWith(".apk", true)) report("apk_install", *args) else report("apk_install_archive", *args)
        for (part in sent.rows("files")) if (!part.yes("reused")) quiet(c.applicationContext, "file_remove", "name" to part.word("name"))
        settle(sent)
    }) { ended(label, it) } }

    /** Follows one install until Android says how it went. Where Android wants the owner's word, its own question opens at once. */
    private fun settle(sent: JsonObject): JsonObject {
        val id = sent["session_id"]?.takeIf { it.isJsonPrimitive }?.asInt ?: return sent; var now = sent; val until = System.currentTimeMillis() + 90_000
        while (now.word("install_state") in setOf("COMMITTED", "PENDING_USER_ACTION") && System.currentTimeMillis() < until) {
            if (now.word("install_state") == "PENDING_USER_ACTION" && now.yes("confirmation_available")) { report("apk_open_confirmation", "session_id" to id); return now }
            Thread.sleep(300); now = quiet(c.applicationContext, "apk_status", "session_id" to id) ?: return now
        }
        return now
    }
    private fun ended(name: String, r: JsonObject) {
        val state = r.word("install_state"); val why = r.word("message"); host.feel.play(if (state == "SUCCESS") "done" else "need")
        if (state == "FAILED" && "permission required" in why) host.sheet("Cần bạn cho phép", "Android chưa cho AI Connector cài ứng dụng. Bật công tắc ở trang sắp mở ra, rồi cài lại.") {
            put(kit.pills(kit.pill("Mở cài đặt", main = true) { host.close(); c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))) }, kit.pill("Để sau") { host.close() }))
        } else host.say(name + ": " + when (state) { "FAILED" -> installWhy(why).replaceFirstChar(Char::lowercase); "PENDING_USER_ACTION" -> "Android đang hỏi bạn có cho cài không."; else -> installed(state).replaceFirstChar(Char::lowercase) + "." })
    }
    private fun installed(state: String) = when (state) {
        "SUCCESS" -> "Đã cài xong"; "COMMITTED" -> "Đã gửi cho Android"; "PENDING_USER_ACTION" -> "Android đã hỏi, chưa được xác nhận"; "FAILED" -> "Cài không được"; "CANCELLED" -> "Đã huỷ"; else -> "Chưa rõ kết quả"
    }
}
