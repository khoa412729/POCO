package com.mobilemcp.pro.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.NativeCapabilities

/** Apps this phone keeps up to date by itself, those with a new version first. */
internal class AppsPage(host: Host) : Page(host) {
    override val title = "Ứng dụng"
    override fun line(now: Snapshot) = when { apps.isEmpty() -> "Theo dõi bản mới và cài thẳng"; waiting > 0 -> "$waiting ứng dụng có bản mới"; else -> "Đang theo dõi ${apps.size} ứng dụng" }
    override val every = 2500L

    private class App(val pkg: String, val name: String, val source: String, val version: String?, val follow: Boolean, val health: JsonObject?)
    private class Seen(val apps: List<App>, val installs: List<JsonObject>, val every: Long, val last: List<JsonObject>, val lastAt: Long)
    override fun read(app: Context): Any? {
        val health = quiet(app, "apk_update_health")?.rows("results").orEmpty().associateBy { it.word("package") }
        val apps = quiet(app, "apk_tracked")?.rows("sources").orEmpty().map { r ->
            val pkg = r.word("package"); App(pkg, LiveWork.app(app, pkg), r.word("source"), runCatching { app.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull(), r.word("track_only") == "true" || r.word("disabled") == "true", health[pkg])
        }
        val plan = quiet(app, "apk_schedule_status")
        return Seen(apps, quiet(app, "apk_sessions")?.rows("sessions").orEmpty().reversed(), if (plan?.yes("periodic") == true) plan["interval_ms"].asLong else 0L, last(plan), plan?.getAsJsonObject("last_result")?.get("checked_at_ms")?.asLong ?: 0L)
    }
    private var apps: List<App> = emptyList(); private var installs: List<JsonObject> = emptyList(); private var wide = false
    /** What the last look at each source said, kept while this page is open. */
    private val found = HashMap<String, JsonObject>()
    /** A look that got no answer leaves what was known before in place, and is only marked as such. */
    private fun keep(pkg: String, r: JsonObject) { found[pkg] = if (r.word("error").isEmpty()) r else (found[pkg]?.deepCopy() ?: JsonObject()).apply { addProperty("error", r.word("error")) } }
    private val waiting get() = apps.count { fresh(it) }
    private fun fresh(a: App) = newer(found[a.pkg], a.version)
    private val head = Slot(); private val list = Slot(); private val past = Slot()

    override fun show(now: Snapshot, seen: Any?) {
        val s = seen as? Seen; if (s != null) { apps = s.apps; installs = s.installs; for (r in s.last) if (r.word("package") !in found) found[r.word("package")] = r }
        head.fill("${s?.every}|${apps.isEmpty()}|${s?.lastAt?.let { Past.ago(it) }}") {
            put(kit.pills(*listOfNotNull(if (apps.isEmpty()) null else kit.pill("Kiểm tra tất cả", main = true) { all() }, kit.pill("Thêm ứng dụng", main = apps.isEmpty()) { add() }).toTypedArray()), 16)
            if (s != null && (apps.isNotEmpty() || s.every > 0)) put(kit.plate().apply { put(kit.toggle(null, "Tự tìm bản mới",
                (if (s.every > 0) "Mỗi ${JobLine.period(s.every)} một lần" else "Đang tắt") + (if (s.lastAt > 0) ". Lần gần nhất: ${Past.ago(s.lastAt)}" else ""), s.every > 0) { schedule(it) }) }, 12)
        }
        val order = apps.sortedWith(compareBy({ !fresh(it) }, { it.name.lowercase() }))
        list.fill(order.joinToString { it.pkg + it.version + it.health?.word("last_tag") + it.health?.word("state") + found[it.pkg]?.word("state") + found[it.pkg]?.word("error") } + (s == null)) {
            addView(kit.section("Đang theo dõi"))
            plate {
                if (apps.isEmpty()) put(kit.row(null, if (s == null) "Đang đọc…" else "Chưa theo dõi ứng dụng nào", if (s == null) null else "Thêm một dự án GitHub để app báo khi có bản mới."))
                for (a in order) {
                    val fresh = fresh(a)
                    put(kit.row(null, a.name, words(a), if (fresh) Look.WAIT else Look.PLAIN, if (fresh && !a.follow) kit.pill("Cập nhật", main = true) { update(a) } else null, icon(a.pkg)) { details(a) })
                }
            }
        }
        past.fill(installs.joinToString { it.word("session_id") + it.word("install_state") + it.word("confirmation_available") } + wide) {
            if (installs.isEmpty()) return@fill
            addView(kit.section("Đã cài gần đây"))
            plate {
                for (r in installs.take(if (wide) 60 else 4)) {
                    val pkg = r.word("package"); val state = r.word("install_state"); val ask = r.word("confirmation_available") == "true"
                    put(kit.row(null, LiveWork.app(c, pkg), installed(state, ask), if (ask || state !in setOf("SUCCESS", "COMMITTED")) Look.WAIT else Look.PLAIN, if (ask) kit.pill("Xác nhận", main = true) { host.run("Đang mở hộp cài của Android…", { cap("apk_open_confirmation", "session_id" to r["session_id"].asInt) }) {} } else null, icon(pkg)))
                }
                if (installs.size > 4) put(kit.pill(if (wide) "Thu gọn" else "Xem cả ${installs.size} lần cài") { wide = !wide; show(now, seen) }.apply { background = kit.touch(null, corner = 0) })
            }
        }
    }
    private fun installed(state: String, ask: Boolean) = when (state) {
        "SUCCESS" -> "Đã cài xong"; "COMMITTED" -> "Đã gửi cho Android"; "PENDING_USER_ACTION" -> if (ask) "Chờ bạn xác nhận" else "Android đã hỏi, chưa được xác nhận"; "FAILED" -> "Cài không được"; "CANCELLED" -> "Đã huỷ"; else -> "Chưa rõ kết quả"
    }
    private fun words(a: App): String {
        val f = found[a.pkg]; val have = a.version?.let { "Đang dùng $it" } ?: "Chưa cài trên máy"
        return when (f?.word("state")) {
            "UPDATE_AVAILABLE" -> if (!fresh(a)) "$have, đã mới nhất" else "Có bản ${f.word("latest_version_normalized")}. $have" + (if (f.word("error").isNotEmpty()) ". Vừa tìm lại không được" else "")
            "SAME_VERSION" -> "$have, đã mới nhất"; "OLDER_VERSION" -> "$have, mới hơn bản ở nguồn"
            "TRACK_ONLY" -> "Bản ở nguồn: ${f.word("latest_version_normalized")}. $have"; "DISABLED" -> "$have. Đang tạm dừng theo dõi"
            "APK_INSPECTION_REQUIRED" -> "$have. Bản ở nguồn: ${f.word("latest_version_normalized")}"; "NOT_VISIBLE_OR_NOT_INSTALLED" -> "Chưa cài. Bản mới nhất: ${f.word("latest_version_normalized")}"
            else -> if (f?.word("error").orEmpty().isNotEmpty() || a.health?.word("state") == "CHECK_FAILED") "$have. Lần tìm gần nhất không được" else have + (a.health?.word("last_tag")?.takeIf { it.isNotEmpty() }?.let { ". Bản ở nguồn: $it" } ?: "")
        }
    }
    private fun icon(pkg: String) = ImageView(c).apply { runCatching { setImageDrawable(c.packageManager.getApplicationIcon(pkg)) }.onFailure { setImageDrawable(c.getDrawable(R.drawable.ic_apps)?.mutate()?.apply { setTint(Ink.DIM) }); setPadding(kit.dp(8), kit.dp(8), kit.dp(8), kit.dp(8)) } }

    private fun all() { host.feel.play("press"); host.run("Đang tìm bản mới cho ${apps.size} ứng dụng…", { cap("apk_check_all").rows("results") }) { got ->
        got.forEach { keep(it.word("package"), it) }; val bad = got.filter { it.word("error").isNotEmpty() }
        if (got.isNotEmpty() && bad.size == got.size) { host.feel.play("need"); host.say(Failed.words(bad[0].word("code").ifEmpty { null }, bad[0].word("error"))); return@run }
        host.feel.play(if (waiting > 0) "ring" else "done"); host.say((if (waiting > 0) "$waiting ứng dụng có bản mới." else "Không có bản mới nào.") + (if (bad.isNotEmpty()) " ${bad.size} nguồn không trả lời." else ""))
    } }
    private fun check(a: App) { host.close(); host.run("Đang tìm bản mới của ${a.name}…", { cap("apk_check", "package" to a.pkg) }) { found[a.pkg] = it; host.feel.play("ring"); host.say(a.name + ": " + words(a).replaceFirstChar(Char::lowercase)) } }
    private fun update(a: App) { host.close(); host.feel.play("press"); host.run((if (a.version == null) "Đang cài " else "Đang cập nhật ") + "${a.name}…", { cap("apk_update", "package" to a.pkg) }) { r ->
        val state = r.getAsJsonObject("installation")?.word("install_state") ?: r.word("install_state"); if (state == "SUCCESS") found.remove(a.pkg)
        host.feel.play(if (state == "SUCCESS") "done" else "need"); host.say(a.name + ": " + (if (state.isEmpty()) "không có bản mới hơn để cài." else installed(state, state == "PENDING_USER_ACTION").replaceFirstChar(Char::lowercase) + "."))
    } }
    /** Looking by the clock only finds new versions. Installing one stays with the owner. */
    private fun schedule(on: Boolean) { host.feel.play("tick"); host.run(if (on) "Đang bật…" else "Đang tắt…", { if (on) cap("apk_schedule", "interval_ms" to DAY) else cap("apk_schedule_cancel") }) {} }
    private fun forget(a: App) = host.sheet("Bỏ theo dõi ${a.name}?", "App sẽ không tìm bản mới của ứng dụng này nữa. Ứng dụng vẫn còn trong máy.") {
        put(kit.pills(kit.pill("Bỏ theo dõi", ruby = true) { host.close(); host.run("Đang bỏ theo dõi…", { cap("apk_untrack", "package" to a.pkg) }) { found.remove(a.pkg); host.feel.play("done"); host.say("Đã bỏ theo dõi ${a.name}.") } },
            kit.pill("Giữ lại") { host.close() }), 16)
    }
    private fun details(a: App) = host.sheet(a.name, words(a)) {
        put(kit.plate().apply { put(kit.row(null, "Nguồn", a.source.removePrefix("https://")) { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.source))) }); put(kit.row(null, "Tên gói", a.pkg)) })
        put(kit.pills(*listOfNotNull(kit.pill("Tìm bản mới", main = !fresh(a)) { check(a) }, if (a.follow) null else kit.pill(if (a.version == null) "Cài đặt" else "Cập nhật", main = fresh(a)) { update(a) },
            c.packageManager.getLaunchIntentForPackage(a.pkg)?.let { open -> kit.pill("Mở ứng dụng") { c.startActivity(open) } }, kit.pill("Bỏ theo dõi") { forget(a) }).toTypedArray()), 16)
    }

    companion object {
        private const val DAY = 86_400_000L
        /** A check says a newer version is out, and that version has not been installed since. */
        private fun newer(check: JsonObject?, installed: String?) = check?.word("state") == "UPDATE_AVAILABLE" && check.word("latest_version_normalized").removePrefix("v") != installed?.removePrefix("v")
        private fun last(plan: JsonObject?) = plan?.getAsJsonObject("last_result")?.rows("results").orEmpty()
        /** How many apps the last look by the clock found a new version of. */
        fun pending(app: Context, plan: JsonObject?) = last(plan).count { r -> newer(r, runCatching { app.packageManager.getPackageInfo(r.word("package"), 0).versionName }.getOrNull()) }
    }

    /** Two steps: find the project, then say which installed app it is. */
    private fun add() = host.sheet("Thêm ứng dụng", "Tìm dự án trên GitHub theo tên.") {
        val field = kit.field("Tên ứng dụng hoặc dự án"); put(field)
        put(kit.pills(kit.pill("Tìm", main = true) {
            val q = field.text.toString().trim(); if (q.isEmpty()) return@pill
            host.close(); host.run("Đang tìm trên GitHub…", { cap("apk_source_search", "query" to q).rows("results") }) { hits -> if (hits.isEmpty()) host.say("Không tìm thấy dự án nào.") else choose(hits) }
        }), 16)
    }
    private fun choose(hits: List<JsonObject>) = host.sheet("Chọn dự án") {
        put(kit.plate().apply { for (h in hits.take(8)) put(kit.row(null, h.word("name"), listOfNotNull(h["stars"]?.takeIf { it.isJsonPrimitive }?.asInt?.let { "$it sao" }, h.word("description").take(90).takeIf { it.isNotEmpty() }).joinToString(" · ")) { which(h) }) })
    }
    private fun which(hit: JsonObject) = host.sheet("Là ứng dụng nào trong máy?", hit.word("name")) {
        val rows = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }; val field = kit.field("Tìm theo tên, hoặc nhập tên gói"); put(field); put(rows, 12)
        val pm = c.packageManager; val mine = runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.sortedBy { it.second.lowercase() } }.getOrDefault(emptyList())
        fun fill(q: String) { rows.removeAllViews(); rows.put(kit.plate().apply {
            val fit = mine.filter { q.isEmpty() || it.second.contains(q, true) || it.first.contains(q, true) }.take(if (q.isEmpty()) 8 else 20)
            for ((pkg, name) in fit) put(kit.row(null, name, pkg, lead = icon(pkg)) { track(pkg, hit) })
            if (q.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) && fit.none { it.first == q }) put(kit.row(R.drawable.ic_apps, q, "Chưa cài trên máy") { track(q, hit) })
            else if (fit.isEmpty()) put(kit.row(null, "Không có ứng dụng nào khớp"))
        }) }
        field.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) = fill(s.toString().trim()); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {} })
        fill("")
    }
    private fun track(pkg: String, hit: JsonObject) { host.close(); host.run("Đang thêm…", { cap("apk_track", "package" to pkg, "source" to hit.word("source")) }) { host.feel.play("done"); host.say("Đã theo dõi " + LiveWork.app(c, pkg) + ".") } }
}
