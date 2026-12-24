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
import com.mobilemcp.pro.service.assetPattern
import com.mobilemcp.pro.service.firstInstall
import com.mobilemcp.pro.service.sourceLink

/** Apps this phone keeps up to date by itself, those with a new version first. */
internal class AppsPage(host: Host) : PackagePage(host) {
    override val title = "Ứng dụng"
    override fun line(now: Snapshot) = when { apps.isEmpty() -> "Theo dõi bản mới và cài thẳng"; waiting > 0 -> "$waiting ứng dụng có bản mới"; else -> "Đang theo dõi ${apps.size} ứng dụng" }
    override val every = 2500L

    /** [plan] is the whole source as it is kept: a change to one part of it is written back with the rest. */
    private class App(val pkg: String, val name: String, val source: String, val version: String?, val follow: Boolean, val health: JsonObject?, val plan: JsonObject) {
        val auto get() = plan.yes("auto_update"); val early get() = plan.yes("prerelease"); val chosen get() = plan.word("asset_regex").isNotEmpty()
        /** Where "prerelease" means something. */
        val marked get() = plan.word("source_type").ifEmpty { Uri.parse(source).host.orEmpty().lowercase() } in setOf("github", "forgejo", "github.com", "codeberg.org")
    }
    private class Seen(val apps: List<App>, val installs: List<JsonObject>, val every: Long, val last: List<JsonObject>, val lastAt: Long)
    override fun read(app: Context): Any? {
        val health = quiet(app, "apk_update_health")?.rows("results").orEmpty().associateBy { it.word("package") }
        val apps = quiet(app, "apk_tracked")?.rows("sources").orEmpty().map { r ->
            val pkg = r.word("package"); App(pkg, LiveWork.app(app, pkg), r.word("source"), runCatching { app.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull(), r.word("track_only") == "true" || r.word("disabled") == "true", health[pkg], r)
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
    private val head = Slot(); private val list = Slot(); private val past = Slot(); private val lists = Slot(); private var daily = false

    override fun show(now: Snapshot, seen: Any?) {
        val s = seen as? Seen; if (s != null) { apps = s.apps; installs = s.installs; daily = s.every > 0; for (r in s.last) if (r.word("package") !in found) found[r.word("package")] = r }
        head.fill("${s?.every}|${apps.isEmpty()}|${s?.lastAt?.let { Past.ago(it) }}") {
            put(kit.pills(*listOfNotNull(if (apps.isEmpty()) null else kit.pill("Kiểm tra tất cả", main = true) { all() }, kit.pill("Thêm ứng dụng", main = apps.isEmpty()) { add() }).toTypedArray()), 16)
            if (s != null && (apps.isNotEmpty() || s.every > 0)) put(kit.plate().apply { put(kit.toggle(null, "Tự tìm bản mới",
                (if (s.every > 0) "Mỗi ${JobLine.period(s.every)} một lần" else "Đang tắt") + (if (s.lastAt > 0) ". Lần gần nhất: ${Past.ago(s.lastAt)}" else ""), s.every > 0) { schedule(it) }) }, 12)
        }
        val order = apps.sortedWith(compareBy({ !fresh(it) }, { it.name.lowercase() }))
        list.fill(order.joinToString { it.pkg + it.version + it.health?.word("last_tag") + it.health?.word("state") + found[it.pkg]?.word("state") + found[it.pkg]?.word("error") + it.auto } + (s == null)) {
            addView(kit.section("Đang theo dõi"))
            plate {
                if (apps.isEmpty()) put(kit.row(null, if (s == null) "Đang đọc…" else "Chưa theo dõi ứng dụng nào", if (s == null) null else "Thêm từ GitHub, GitLab, Codeberg, F-Droid hoặc một trang tải, app sẽ báo khi có bản mới."))
                for (a in order) {
                    val fresh = fresh(a)
                    put(kit.row(null, a.name, words(a), if (fresh) Look.WAIT else Look.PLAIN, if (fresh && !a.follow) kit.pill("Cập nhật", main = true) { update(a) } else null, icon(a.pkg)) { details(a) })
                }
            }
        }
        lists.fill(apps.isEmpty()) {
            addView(kit.section("Danh sách theo dõi"))
            plate {
                if (apps.isNotEmpty()) put(kit.row(R.drawable.ic_share, "Xuất ra tệp", "Để dành, hoặc mang sang máy khác") { export() })
                put(kit.row(R.drawable.ic_paper, "Nhập từ tệp", "Nhận cả danh sách của Obtainium. Ứng dụng trùng sẽ lấy theo tệp mới") { import() })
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
    private fun words(a: App): String {
        val f = found[a.pkg]; val have = a.version?.let { "Đang dùng $it" } ?: "Chưa cài trên máy"
        return (if (a.auto) "Tự cài. " else "") + when (f?.word("state")) {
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
    private fun update(a: App) { host.close(); host.feel.play("press"); host.run((if (a.version == null) "Đang cài " else "Đang cập nhật ") + "${a.name}…", {
        val r = cap("apk_update", "package" to a.pkg); val sent = r.getAsJsonObject("installation") ?: return@run r to null; val done = settle(sent)
        // Android has its own copy by now. What was fetched for this update alone goes.
        if (done.word("install_state") in setOf("SUCCESS", "PENDING_USER_ACTION")) for (f in listOf(r) + r.getAsJsonObject("archive_parts")?.rows("files").orEmpty()) if (!f.yes("reused") && f.word("name").isNotEmpty()) quiet(c.applicationContext, "file_remove", "name" to f.word("name"))
        r to done
    }) { (r, done) -> when {
        done != null -> { if (done.word("install_state") == "SUCCESS") found.remove(a.pkg); ended(a.name, done) }
        r.word("state") == "MULTIPLE_MATCHES" -> files(a.name, r) { name -> change(a.plan, "asset_regex" to assetPattern(name)); update(a) }
        firstInstall(r) != null -> install(firstInstall(r)!!, a.pkg, a.name, passing = !r.yes("reused"))
        else -> { host.feel.play("need"); host.say(a.name + ": " + none(r)) }
    } } }
    /** Why there was nothing to install. */
    private fun none(r: JsonObject) = when (r.word("state")) {
        "NO_MATCH" -> "nguồn không có tệp cài nào hợp với máy này."; "BASE_SELECTION_REQUIRED" -> "không rõ phần nào trong gói là ứng dụng chính."
        "OLDER_VERSION" -> "bản ở nguồn cũ hơn bản trong máy."; else -> "không có bản mới hơn để cài."
    }
    /** The release holds several files for this phone. What the owner picks is remembered by its name, less the numbers in it. */
    private fun files(name: String, r: JsonObject, then: (String) -> Unit) { host.feel.play("need"); host.sheet("Chọn tệp cho $name", "Nguồn có nhiều tệp cùng hợp với máy này. App sẽ nhớ lựa chọn cho các lần sau.") {
        put(kit.plate().apply { for (f in r.rows("compatible_assets").take(30)) put(kit.row(R.drawable.ic_install, f.word("name"), f["size"]?.takeIf { it.isJsonPrimitive }?.asLong?.let { android.text.format.Formatter.formatFileSize(c, it) }) { host.close(); then(f.word("name")) }) })
    } }
    /** Writes one change back into the source as it is kept. Null takes that part out. */
    private fun change(plan: JsonObject, vararg parts: Pair<String, Any?>) {
        val next = plan.deepCopy(); for ((k, v) in parts) { next.remove(k); if (v != null) next.add(k, NativeCapabilities.objectOf(k to v)[k]) }
        next.addProperty("op", "apk_track"); if (!NativeCapabilities.get(c.applicationContext).handle(com.mobilemcp.pro.model.CommandRequest(null, "capability", next)).success) throw IllegalStateException("apk_track")
    }
    private fun set(a: App, waiting: String, vararg parts: Pair<String, Any?>, after: () -> Unit = {}) = host.run(waiting, { change(a.plan, *parts); after() }) {}
    /** An app that installs by itself needs the daily look, so turning it on turns that on as well. */
    private fun auto(a: App, on: Boolean) { host.feel.play("tick"); val any = on || apps.any { it.pkg != a.pkg && it.auto }; val look = on || daily
        set(a, if (on) "Đang bật…" else "Đang tắt…", "auto_update" to if (on) true else null) { if (look) cap("apk_schedule", "interval_ms" to DAY, "auto_update" to any) } }
    private fun versions(a: App) { host.close(); host.run("Đang đọc các bản của ${a.name}…", { cap("apk_versions", "package" to a.pkg).rows("versions") }) { all -> if (all.isEmpty()) host.say("Nguồn này chưa phát hành bản nào.") else host.sheet("Chọn bản của ${a.name}", a.version?.let { "Đang dùng $it" }) {
        put(kit.plate().apply { for (v in all.take(30)) { val at = runCatching { java.time.Instant.parse(v.word("published_at")).toEpochMilli() }.getOrNull()
            put(kit.row(null, v.word("tag"), listOfNotNull(if (v.yes("prerelease")) "Bản thử nghiệm" else null, at?.let { Past.ago(it) }).joinToString(" · ").replaceFirstChar(Char::uppercase)) { host.close(); one(a, v.word("tag")) }) } })
    } } }
    /** Fetches one release and shows what it is. The source goes on following the newest. */
    private fun one(a: App, tag: String, file: String? = null) { host.run("Đang tải ${a.name} $tag…", { report("apk_prepare", *listOfNotNull("package" to a.pkg, "tag" to tag, file?.let { "asset_name" to it }).toTypedArray()) }) { r ->
        if (r.word("name").isNotEmpty()) offer(r.word("name"), passing = !r.yes("reused")) else if (r.word("state") == "MULTIPLE_MATCHES") files(a.name, r) { name -> change(a.plan, "asset_regex" to assetPattern(name)); one(a, tag, name) } else { host.feel.play("need"); host.say(a.name + ": " + none(r)) }
    } }

    private fun export() { host.feel.play("press"); host.run("Đang xuất danh sách…", {
        val app = NativeCapabilities.get(c.applicationContext); val name = freeName("ung-dung-theo-doi.json", names()); app.place(name).writeText(cap("apk_export_sources").toString())
        val folder = SettingsPage.folder(c.applicationContext); if (folder != null) cap("tree_export", "name" to name, "destination" to name, "mime" to "application/json"); name to folder
    }) { (name, folder) -> host.feel.play("done"); host.sheet("Đã xuất danh sách", "Tệp $name nằm ở trang Tệp" + (if (folder != null) ", và trong thư mục $folder." else ".")) {
        put(kit.pills(kit.pill("Gửi sang ứng dụng khác", main = true) { host.close(); host.run("Đang mở hộp chia sẻ…", { cap("file_share", "name" to name, "sha256" to cap("file_info", "name" to name).word("sha256"), "mime" to "application/json") }) {} }, kit.pill("Đóng") { host.close() }))
    } } }
    private fun import() { host.feel.play("press"); host.pick(photo = false) { uri -> host.run("Đang nhập danh sách…", {
        val f = NativeCapabilities.get(c.applicationContext).take(uri, "nhap-danh-sach.json")
        try { cap("apk_import_sources", "name" to f.name, "sha256" to cap("file_info", "name" to f.name).word("sha256")).rows("results") } finally { f.delete() }
    }) { got -> val fine = got.count { it.yes("imported") }; host.feel.play(if (fine > 0) "done" else "need")
        host.say(if (fine == 0) "Tệp này không có ứng dụng nào nhận được." else "Đã nhập $fine ứng dụng." + (if (fine < got.size) " ${got.size - fine} mục không nhận được." else "")) } } }
    /** Looking by the clock installs only the apps the owner set to install by themselves. */
    private fun schedule(on: Boolean) { host.feel.play("tick"); host.run(if (on) "Đang bật…" else "Đang tắt…", { if (on) cap("apk_schedule", "interval_ms" to DAY, "auto_update" to apps.any { it.auto }) else cap("apk_schedule_cancel") }) {} }
    private fun forget(a: App) = host.sheet("Bỏ theo dõi ${a.name}?", "App sẽ không tìm bản mới của ứng dụng này nữa. Ứng dụng vẫn còn trong máy.") {
        put(kit.pills(kit.pill("Bỏ theo dõi", ruby = true) { host.close(); host.run("Đang bỏ theo dõi…", { cap("apk_untrack", "package" to a.pkg) }) { found.remove(a.pkg); host.feel.play("done"); host.say("Đã bỏ theo dõi ${a.name}.") } },
            kit.pill("Giữ lại") { host.close() }), 16)
    }
    private fun details(a: App) = host.sheet(a.name, words(a)) {
        put(kit.plate().apply { put(kit.row(null, "Nguồn", a.source.removePrefix("https://")) { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.source))) }); put(kit.row(null, "Tên gói", a.pkg))
            if (!a.follow) put(kit.toggle(null, "Tự cài bản mới", if (a.auto && !daily) "Đang chờ: hãy bật Tự tìm bản mới" else if (a.auto) "Mỗi ngày tìm một lần, có là tải và cài, kể cả bằng mạng di động. Android có thể hỏi lại bạn" else "Đang tắt, có bản mới thì chỉ báo", a.auto) { on -> host.close(); auto(a, on) })
            if (a.marked) put(kit.toggle(null, "Nhận cả bản thử nghiệm", if (a.early) "Có thể gặp lỗi nhiều hơn bản chính thức" else "Đang tắt, chỉ lấy bản chính thức", a.early) { on -> host.feel.play("tick"); host.close(); set(a, if (on) "Đang bật…" else "Đang tắt…", "prerelease" to if (on) true else null) { found.remove(a.pkg) } })
            put(kit.row(null, "Chọn bản khác", "Cài một bản cũ hơn hoặc bản thử nghiệm") { versions(a) })
            if (a.chosen) put(kit.row(null, "Chọn lại tệp cài", "App đang nhớ loại tệp bạn đã chọn") { host.close(); host.run("Đang bỏ lựa chọn cũ…", { change(a.plan, "asset_regex" to null) }) { update(App(a.pkg, a.name, a.source, a.version, a.follow, a.health, a.plan.deepCopy().apply { remove("asset_regex") })) } })
        })
        put(kit.pills(*listOfNotNull(kit.pill("Tìm bản mới", main = !fresh(a)) { check(a) }, if (a.follow) null else kit.pill(if (a.version == null) "Cài về máy" else "Cập nhật", main = fresh(a)) { update(a) },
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
    private fun add() = host.sheet("Thêm ứng dụng", "Gõ tên để tìm trên GitHub, hoặc dán link GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid hay một trang tải.") {
        val field = kit.field("Tên hoặc link"); put(field)
        put(kit.pills(kit.pill("Tiếp", main = true) {
            val q = field.text.toString().trim(); if (q.isEmpty()) return@pill
            sourceLink(q)?.let { link -> host.close(); val host = Uri.parse(link).host.orEmpty(); val pkg = Uri.parse(link).lastPathSegment.orEmpty()
                val hit = NativeCapabilities.objectOf("source" to link, "name" to link.removePrefix("https://")); if (("f-droid.org" in host || "izzysoft.de" in host) && '.' in pkg) track(pkg, hit) else which(hit); return@pill }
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
            if (q.isEmpty()) put(kit.row(R.drawable.ic_install, "Chưa cài trong máy", "App tải bản mới nhất về, xem đó là ứng dụng nào rồi hỏi bạn có cài không") { host.close(); first(hit) })
            val fit = mine.filter { q.isEmpty() || it.second.contains(q, true) || it.first.contains(q, true) }.take(if (q.isEmpty()) 8 else 20)
            for ((pkg, name) in fit) put(kit.row(null, name, pkg, lead = icon(pkg)) { track(pkg, hit) })
            if (q.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) && fit.none { it.first == q }) put(kit.row(R.drawable.ic_apps, q, "Chưa cài trên máy") { track(q, hit) })
            else if (fit.isEmpty()) put(kit.row(null, "Không có ứng dụng nào khớp"))
        }) }
        field.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) = fill(s.toString().trim()); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {} })
        fill("")
    }
    /** An app the phone does not have yet: its own file says what it is called. */
    private fun first(hit: JsonObject, file: String? = null) { host.run("Đang tải ${hit.word("name")}…", {
        val s = cap("apk_select", *listOfNotNull("source" to hit.word("source"), file?.let { "asset_name" to it }).toTypedArray()); val got = s["selected"]?.takeIf { it.isJsonObject }?.asJsonObject ?: return@run s to ""
        val name = freeName(got.word("name"), names()); cap("apk_download", "url" to got.word("url"), "name" to name); val r = cap("apk_inspect", "name" to name); val pkg = r.word("package")
        if (pkg.isNotEmpty()) change(NativeCapabilities.objectOf("package" to pkg, "source" to hit.word("source")), "asset_regex" to file?.let(::assetPattern)); s to name
    }) { (s, name) -> if (name.isNotEmpty()) offer(name, passing = true) else if (s.word("state") == "MULTIPLE_MATCHES") files(hit.word("name"), s) { first(hit, it) } else { host.feel.play("need"); host.say(hit.word("name") + ": " + none(s)) } } }
    private fun track(pkg: String, hit: JsonObject) { host.close(); host.run("Đang thêm…", { cap("apk_track", "package" to pkg, "source" to hit.word("source")) }) { host.feel.play("done"); host.say("Đã theo dõi " + LiveWork.app(c, pkg) + ".") } }
}
