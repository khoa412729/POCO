package com.mobilemcp.pro

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.NativeJobEngine
import kotlinx.coroutines.*

private fun JsonObject.field(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
private fun JsonObject.rows(key: String) = getAsJsonArray(key)?.map { it.asJsonObject }.orEmpty()
private fun JsonObject.metrics(vararg names: String) = names.mapNotNull { name ->
    field(name).takeIf { it.isNotEmpty() }?.let { name.replace('_',' ').replaceFirstChar(Char::uppercase) + "   " + it }
}.joinToString("\n")

/** All data and actions use the same application-scoped engines as the socket. */
class OperationsActivity : AppCompatActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val section by lazy { intent.getStringExtra("section") }
    private lateinit var body: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var refresh: MaterialButton
    private var query = ""
    private val cards = mutableListOf<Pair<View,String>>()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.label(value: String, size: Int = 15, bold: Boolean = false) {
        addView(TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(getColor(if (bold) R.color.text_primary else R.color.text_secondary))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0,dp(5),0,dp(5))
        })
    }
    private fun LinearLayout.button(value: String, click: () -> Unit): MaterialButton {
        val button = MaterialButton(context,null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = value
            isAllCaps = false
            setOnClickListener { click() }
        }
        addView(button)
        return button
    }
    private fun card(title: String, summary: String, actions: LinearLayout.() -> Unit = {}) {
        val box = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(getColor(R.color.surface_card))
            layoutParams = LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(10) }
        }
        val content = column().apply {
            setPadding(dp(18),dp(12),dp(18),dp(12))
            label(title,17,true)
            if (summary.isNotEmpty()) label(summary)
            actions()
        }
        box.addView(content)
        body.addView(box)
        cards.add(box to "$title $summary")
    }
    private fun filter() {
        for ((view,text) in cards) view.visibility = if (text.contains(query,true)) View.VISIBLE else View.GONE
    }
    private fun detail(title: String, value: String) {
        val text = TextView(this).apply {
            this.text = value.ifEmpty { "No results" }
            textSize = 16f
            setTextIsSelectable(true)
            setPadding(dp(24),dp(12),dp(24),dp(12))
        }
        AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton("Close",null).show()
    }
    private fun ask(title: String, hint: String, use: (String) -> Unit) {
        val input = EditText(this).apply { this.hint = hint; isSingleLine = true }
        AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel",null)
            .setPositiveButton(title) { _,_ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(use) }.show()
    }
    private fun answer(op: String, args: Array<out Pair<String,Any?>>) = NativeCapabilities.get(applicationContext)
        .handle(CommandRequest(null,"capability",NativeCapabilities.objectOf("op" to op,*args)))
    private fun cap(op: String, vararg args: Pair<String,Any?>): JsonObject {
        val response = answer(op,args)
        if (!response.success) error(response.error ?: "Operation failed")
        return checkNotNull(response.data)
    }
    /** Debian's own report, which says what happened also when the action did not succeed. */
    private fun compute(vararg args: Pair<String,Any?>): JsonObject =
        answer("computing",args).let { it.data ?: error(it.error ?: "Operation failed") }
    private fun job(command: String,id: String): JsonObject {
        val response = NativeJobEngine.get(applicationContext).handle(
            CommandRequest(null,command,NativeCapabilities.objectOf("job_id" to id)))
        return response.data ?: error(response.error ?: "Receipt unavailable")
    }
    private fun <T> request(work: () -> T, show: (T) -> Unit) {
        scope.launch {
            progress.visibility = View.VISIBLE
            refresh.isEnabled = false
            body.isEnabled = false
            try {
                val result = withContext(Dispatchers.IO) { work() }
                if (!isFinishing) show(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isFinishing) detail("Could not complete", e.message ?: "Refresh to check the current state")
            } finally {
                progress.visibility = View.GONE
                refresh.isEnabled = true
                body.isEnabled = true
            }
        }
    }
    private fun report(title: String, work: () -> String) = request(work) { detail(title,it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = column().apply { setPadding(dp(18),dp(12),dp(18),0) }
        val bar = LinearLayout(this)
        bar.button("‹  Home") { finish() }
        bar.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        refresh = bar.button("Refresh") { load() }
        root.addView(bar)
        root.label(when(section) {
            "apps" -> "Apps & updates"
            "files" -> "Files & OCR"
            "jobs" -> "Job history"
            else -> "Device & tools"
        },26,true)
        root.addView(EditText(this).apply {
            hint = "Filter this list"
            isSingleLine = true
            doAfterTextChanged { query = it.toString().trim(); filter() }
        })
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        root.addView(progress)
        body = column().apply { setPadding(0,0,0,dp(32)) }
        root.addView(ScrollView(this).apply { addView(body) },LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        load()
    }
    private fun load() {
        val operations = when(section) {
            "apps" -> listOf("apk_tracked","apk_sessions","apk_schedule_status","apk_update_health")
            "files" -> listOf("file_list","catalog")
            "jobs" -> listOf("jobs","job_list")
            else -> listOf("device","catalog","apk_installer_connection")
        }
        request({ operations.associateWith { cap(it) } }) { data ->
            body.removeAllViews()
            cards.clear()
            when(section) {
                "apps" -> apps(data)
                "files" -> files(data)
                "jobs" -> {
                    val stats = data.getValue("jobs")
                    body.label(stats.field("total")+" jobs · "+stats.field("active")+" running")
                    jobs(data.getValue("job_list"))
                }
                else -> tools(data)
            }
            filter()
        }
    }

    private fun apps(data: Map<String,JsonObject>) {
        val records = data.getValue("apk_sessions").rows("sessions")
        val sources = data.getValue("apk_tracked").rows("sources")
        val health = data.getValue("apk_update_health").rows("results").associateBy { it.field("package") }
        val schedule = data.getValue("apk_schedule_status")
        card("App sources", "${sources.size} tracked · ${records.size} install receipts\n" +
                schedule.metrics("scheduled","periodic","interval_ms")) {
            button("Choose APK") { startActivity(Intent(context,ApkInstallerActivity::class.java)) }
            button("Find a source") {
                ask("Search GitHub","App or project") { q ->
                    request({ cap("apk_source_search","query" to q).rows("results") }) { hits ->
                        if (hits.isEmpty()) detail("Search","No matching repositories")
                        else AlertDialog.Builder(context).setTitle("Select a repository")
                            .setItems(hits.map { it.field("name") }.toTypedArray()) { _,index ->
                                val url = hits[index].field("source")
                                ask("Track source", "Android package name") { pkg ->
                                    report("Tracked source") {
                                        cap("apk_track","package" to pkg,"source" to url).metrics("package","source")
                                    }
                                }
                            }.show()
                    }
                }
            }
            if (sources.isNotEmpty()) button("Check all for updates") {
                report("Release checks") { cap("apk_check_all").rows("results").joinToString("\n\n") {
                    it.metrics("package","state","installed_version_name","latest_version_normalized","error") } }
            }
        }
        for (item in sources) {
            val pkg = item.field("package")
            card(pkg,item.field("source")+"\n"+health[pkg]?.metrics("state","last_tag").orEmpty()) {
                button("Check release") { report(pkg) {
                    cap("apk_check","package" to pkg).metrics("state","installed_version_name","latest_version_normalized")
                } }
                if (item.field("track_only") != "true" && item.field("disabled") != "true") {
                    button("Install available update") { report(pkg) {
                        val result = cap("apk_update","package" to pkg)
                        val receipt = result.getAsJsonObject("installation")
                        result.metrics("state","effective_backend","install_state") + "\n" +
                            receipt?.metrics("session_id","outcome_verified","message").orEmpty()
                    } }
                }
            }
        }
        body.label("Installation history",18,true)
        for (row in records.asReversed()) {
            card(row.field("package"),row.metrics("install_state","session_id","version_code",
                "currently_installed_version_code","outcome_verified")) {
                if (row.field("confirmation_available") == "true") button("Open Android confirmation") {
                    report("Installation") { cap("apk_open_confirmation","session_id" to row["session_id"].asInt)
                        .metrics("confirmation_open_requested","outcome_verified") }
                }
            }
        }
    }

    private fun jobs(page: JsonObject) {
        for (item in page.rows("items")) {
            val id = item.field("job_id")
            card(item.field("state")+" · "+item.field("next_step")+" / "+item.field("total"),
                    id+"\n"+item.metrics("phase","reason","elapsed_ms")) {
                button("Step receipts") { report("Job details") {
                    val r = job("job_status",id)
                    r.metrics("job_id","state","reason","phase") + "\n\n" +
                        r.rows("receipts").joinToString("\n\n") {
                            it.metrics("step","action","dispatch_ack","post_observed","elapsed_ms")
                        }
                } }
                if (item.field("state") == "RUNNING") button("Cancel job") {
                    report("Job state") { job("job_cancel",id).metrics("cancel_requested","state","reason") }
                }
            }
        }
        if (page["has_more"].asBoolean) body.button("Load older jobs") {
            val offset = page["offset"].asInt + page.rows("items").size
            request({ cap("job_list","offset" to offset) }) { next ->
                body.removeViewAt(body.childCount-1)
                jobs(next)
                filter()
            }
        }
    }

    private fun files(data: Map<String,JsonObject>) {
        val files = data.getValue("file_list").rows("files")
        val folder = data.getValue("catalog")["tree_granted"].asBoolean
        card("Private file bridge", "${files.size} files · " + if (folder) "Shared folder connected" else "Select a shared folder on Home to import or export") {
            if (folder) button("Import from shared folder") {
                request({ cap("tree_list").rows("children").filter { it.field("mime") != "vnd.android.document/directory" } }) { items ->
                    val names = items.map { it.field("name") }.toTypedArray()
                    AlertDialog.Builder(context).setTitle("Import file").setItems(names) { _,i ->
                        report("Imported") { cap("tree_import","source" to names[i],"name" to names[i]).metrics("name","size","sha256") }
                    }.show()
                }
            }
        }
        for (file in files) {
            val name = file.field("name")
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                name.substringAfterLast('.').lowercase()) ?: "application/octet-stream"
            card(name,Formatter.formatFileSize(this,file["size"].asLong)) {
                button("Verify checksum") { report(name) { cap("file_info","name" to name).field("sha256") } }
                if (mime.startsWith("image/") || mime == "application/octet-stream") button("Read image text") {
                    report("Recognized text") { cap("image_ocr","name" to name).field("text") }
                }
                if (name.endsWith(".apk",true)) button("Inspect APK") { report(name) {
                    cap("apk_inspect","name" to name).metrics("package","version_name","version_code","state") } }
                if (folder) button("Export to shared folder") { report("Export") {
                    cap("tree_export","name" to name,"destination" to name,"mime" to mime).metrics("name","verified","sha256") } }
            }
        }
    }

    private fun tools(data: Map<String,JsonObject>) {
        val device = data.getValue("device")
        val catalog = data.getValue("catalog")
        val terminal = catalog.getAsJsonObject("terminal")
        card(device.field("model"), device.metrics("sdk","battery_level","charging","locked") +
                "\n" + device["network"].asJsonObject.metrics("validated","metered")) {
            button("Media sessions") { report("Media") {
                cap("media_list").rows("sessions").joinToString("\n\n") { it.metrics("package","state") } } }
            button("Notification titles") { ask("View titles","Android package name") { pkg ->
                report(pkg) { cap("notifications","package" to pkg).rows("notifications").joinToString("\n") { it.field("title") } }
            } }
        }
        card("Embedded shell",terminal.metrics("activation","adb_connected","pty_host_present") +
                "\n" + data.getValue("apk_installer_connection").metrics("installer_backend","embedded_installer_available")) {
            button("Test shell connection") { report("Shell probe") {
                cap("embedded_shell_probe").metrics("connected","server_uid","stdin_roundtrip_verified","outcome_verified")
            } }
            button("Wireless ADB") { startActivity(Intent(context,WirelessAdbActivity::class.java)) }
        }
        val connectivity = catalog.getAsJsonObject("connectivity")
        fun link(name: String) = if (connectivity[name]?.asBoolean == true) "đã kết nối" else "chưa kết nối"
        card("Kết nối nền", "ADB trong "+getString(R.string.app_name)+": " + link("native_adb") +
            "\nEmbedded Shell: " + link("embedded_shell")) {
            button("Kiểm tra lại") { report("Kiểm tra kết nối") {
                val check = cap("embedded_shell_probe")
                if (check["outcome_verified"]?.asBoolean == true) "Đã chạy lệnh và kiểm tra phản hồi."
                else "Chưa xác minh được shell. Kiểm tra Wi-Fi và Wireless Debugging."
            } }
        }
        val debian = catalog.getAsJsonObject("computing")
        if (debian["packaged"].asBoolean) {
            fun action(verb: String) = compute("action" to verb)
            val vm = debian.getAsJsonObject("terminal")
            val account = if (debian["enrollment_present"].asBoolean) "Đã lưu phiên" else "Chưa liên kết"
            val linux = if (debian["debian_configured"].asBoolean) "Đã cấu hình SSH" else "Chưa cấu hình SSH"
            card("Remote Desktop Commander", account+" · "+debian.field("rdc_phase")+"\nChạy trong ứng dụng "+getString(R.string.app_name)) {
                button(if (debian["enabled"].asBoolean) "Dừng RDC" else "Bật RDC") {
                    request({ action(if (debian["enabled"].asBoolean) "stop" else "start") }) { load() }
                }
                if (debian["pairing_available"].asBoolean) button("Liên kết Desktop Commander") {
                    request({ action("authorize") }) { load() }
                }
                button("Làm mới") { load() }
            }
            card("Debian · Linux Terminal",linux+" · "+vm.field("launch")) {
                button("Kiểm tra SSH") { report("Debian") {
                    action("probe").metrics("stdout","stderr","exit_code","error")
                } }
                if (vm["available"].asBoolean) {
                    button("Khởi động Debian trong nền") { report("Linux Terminal") {
                        action("vm_start").metrics("launch","stdout","error")
                    } }
                    // A new Terminal window starts the VM again; show the existing one instead.
                    button("Mở Terminal hiện tại") { report("Linux Terminal") {
                        val result = action("vm_open")
                        result.field("terminal_open_message")+"\n\n"+result.metrics("terminal_open","vm_state","last_terminal_failure")
                    } }
                    val enabled = vm["resume"].asBoolean
                    button(if (enabled) "Tắt tự khởi động Debian" else "Khởi động Debian cùng "+getString(R.string.app_name)) {
                        request({ compute("action" to "vm_resume","enabled" to !enabled) }) { load() }
                    }
                }
            }
        }
        val operations = catalog.getAsJsonArray("operations").map { it.asString }
        card("Native operations", "${operations.size} operations · Protocol "+catalog.field("protocol")) {
            button("Browse operations") { detail("Native catalog",operations.joinToString("\n")) }
            button("Third-party notices") { report("Notices") { assets.open("notices/NOTICE.txt").bufferedReader().use { it.readText() } } }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
