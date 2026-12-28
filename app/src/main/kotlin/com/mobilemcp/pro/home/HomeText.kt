package com.mobilemcp.pro.home

import com.google.gson.JsonObject
import com.mobilemcp.pro.service.EmbeddedRdc
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.NativeCapabilities
import com.mobilemcp.pro.service.NativeJobEngine
import com.mobilemcp.pro.service.Overall
import com.mobilemcp.pro.service.Part
import com.mobilemcp.pro.service.PartState
import com.mobilemcp.pro.service.Readiness
import com.mobilemcp.pro.service.Where
import com.mobilemcp.pro.service.Work
import com.mobilemcp.pro.service.WorkWords

/** What the owner can do from the home screen. */
internal enum class Act(val label: String) {
    RECONNECT("Kết nối lại"), TERMINAL("Mở Terminal"), STOP_JOB("Dừng lại"), STEPS("Xem các bước"), WORK("Xem chi tiết"),
    ACCESSIBILITY("Bật Trợ năng"), WIRELESS("Mở phần ADB"), REMOTE_ON("Bật lại"), PAIR("Liên kết"),
    START_DEBIAN("Bật Debian"), RECHECK("Kiểm tra lại"), BACK("Quay lại")
}

/** One job as the owner reads it, from its receipt. [app] is the name of the app it works in. */
internal class JobLine(private val r: JsonObject, val app: String? = null) {
    private fun word(k: String) = r[k]?.takeIf { it.isJsonPrimitive }?.asString
    private fun number(k: String) = r[k]?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
    val id = word("job_id").orEmpty(); val state = word("state").orEmpty(); val sender = word("sender")
    val total = maxOf(1, number("total").toInt()); val done = number("next_step").toInt().coerceIn(0, total)
    val updated = number("updated_ms"); val elapsed = number("elapsed_ms"); val created = number("created_ms").takeIf { it > 0 } ?: updated
    val named = word("title"); val title = named ?: ("Tiến trình $total bước" + (app?.let { " trong $it" } ?: ""))
    val running get() = state == "RUNNING"; val finished get() = state == "DONE"
    /** What the step under way does. */
    val action = WorkWords.step(word("active_action"))
    val where: String get() = "Bước ${minOf(done + 1, total)} trong $total" + (if (running && action != null) ": " + action.replaceFirstChar(Char::lowercase) else "")
    val result: String get() = when (state) {
        "RUNNING" -> "$where." + (sender?.let { " Do $it gửi." } ?: "")
        "DONE" -> (if (total > 1) "Xong cả $total bước" else "Xong") + (if (elapsed > 0) " sau ${span(elapsed)}." else ".")
        "OUTCOME_UNCERTAIN" -> "Chưa rõ kết quả ở bước ${minOf(done + 1, total)} trong $total. Hãy xem lại trước khi cho chạy tiếp."
        "CANCELLED" -> "Đã dừng ở bước ${minOf(done + 1, total)} trong $total."
        else -> "Không xong ở bước ${minOf(done + 1, total)} trong $total."
    }
    companion object {
        fun span(ms: Long): String { val s = (ms + 500) / 1000; return if (s < 1) "chưa tới 1 giây" else if (s < 60) "$s giây" else "${s / 60} phút" + (if (s % 60 > 0) " ${s % 60} giây" else "") }
    }
}

/** One thing under way, ready to be shown: a job, or a piece of work that is not a job. */
internal class Doing(val title: String, val about: String, val since: Long, val where: Where, val job: JobLine? = null, val afar: Boolean = false, val waiting: Boolean = false, val times: Int = 1) {
    val way: Way? get() = WAYS[where]
    companion object {
        private val WAYS = mapOf(Where.SCREEN to Way.SCREEN, Where.SHELL to Way.ADB, Where.DEBIAN to Way.DEBIAN)
        /** An assistant left open in Debian that has started nothing is there, but is not at work. */
        private val ASSISTANTS = setOf("Claude Code", "Codex")
        fun of(jobs: List<JobLine>, work: List<Work>): List<Doing> =
            jobs.filter { it.running }.map { Doing(it.title, it.result, it.created, Where.SCREEN, it) } + work.map { w ->
                val waiting = w.where == Where.DEBIAN && w.title in ASSISTANTS && w.doing == null
                Doing(w.title, (WorkWords.tools(w.names)?.let { "$it · " } ?: "") + w.where.label + (w.from?.let { " · gửi $it" } ?: "") + (if (w.times > 1) " · lần ${w.times}" else "") + (w.doing?.let { " · đang " + it.replaceFirstChar(Char::lowercase) } ?: if (waiting) " · đang mở, chưa chạy lệnh nào" else ""),
                    w.since, w.where, afar = w.from != null, waiting = waiting)
            }
    }
}

/** One thing that is over. */
internal class Past(val title: String, val result: String, val at: Long, val fine: Boolean, val where: Where, val job: JobLine? = null) {
    companion object {
        fun of(jobs: List<JobLine>, work: List<Work>): List<Past> = (jobs.filter { !it.running }.map { Past(it.title, it.result, it.updated, it.finished, Where.SCREEN, it) } +
            work.map { Past(it.title, (WorkWords.tools(it.names)?.let { t -> "$t · " } ?: "") + it.where.label + (it.from?.let { f -> " · gửi $f" } ?: "") + (if (it.times > 1) " · ${it.times} lần" else "") + (if (!it.outcomeKnown) " · đã kết thúc, chưa rõ kết quả" else if (it.fine) "" else " · không xong"), it.until, it.fine, it.where) }).sortedByDescending { it.at }
        /** The same for something that began then, or was kept then. */
        fun since(at: Long, now: Long = System.currentTimeMillis()): String = if (now - at < 60_000) "mới đây" else ago(at, now)
        fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
            val s = (now - at) / 1000; val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT)
            return when { s < 60 -> "vừa xong"; s < 3600 -> "${s / 60} phút trước"; day.format(at) == day.format(now) -> java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(at); else -> java.text.SimpleDateFormat("dd/MM", java.util.Locale.ROOT).format(at) }
        }
    }
}

/** Everything the screens show, read at one moment so they never disagree. */
internal class Snapshot(val state: HomeState, val jobs: List<JobLine>, all: List<Doing>, val past: List<Past>, val total: Int = jobs.size, val computing: JsonObject = JsonObject()) {
    val doing = all.filter { !it.waiting }; val waiting = all.filter { it.waiting }
    companion object {
        /** Reads the whole state of the phone once. It touches files and the system, so never on the screen's own thread. */
        fun read(app: android.content.Context): Snapshot {
            val computing = EmbeddedRdc.status(app)
            val state = HomeState(Readiness.now(app, computing = computing))
            val listed = runCatching { NativeJobEngine.get(app).list(NativeCapabilities.objectOf("limit" to 12)) }.getOrNull()
            val jobs = listed?.getAsJsonArray("items")?.map { it.asJsonObject }?.map { r -> JobLine(r, r.word("app").takeIf { it.isNotEmpty() }?.let { LiveWork.app(app, it) }) }?.filter { it.state != "UNREADABLE" }.orEmpty()
            val work = runCatching { LiveWork.all(EmbeddedRdc.remoteWork()) }.getOrDefault(emptyList())
            return Snapshot(state, jobs, Doing.of(jobs, work), Past.of(jobs, LiveWork.recent()), listed?.get("total")?.asInt ?: jobs.size, computing)
        }
    }
    fun used(w: Way) = if (w == Way.REMOTE) doing.any { it.afar } else doing.any { it.way == w }
    /** One line for the places that have only one: the notification, the strip under a page. */
    val line: String get() = doing.firstOrNull()?.let { it.title + (if (doing.size > 1) " và ${doing.size - 1} tiến trình nữa" else "") } ?: "Không có gì đang chạy"
}

internal class HomeText(val title: String, val sub: String, val first: Act?, val second: Act? = null)

/** Words for what [Readiness] measured. It concludes nothing of its own. */
internal class HomeState(private val ready: Readiness) {
    fun part(w: Way): Part = ready.parts.getValue(when (w) { Way.REMOTE -> "remote_access"; Way.SCREEN -> "screen"; Way.ADB -> "adb"; Way.DEBIAN -> "debian" })
    fun part(name: String): Part = ready.parts.getValue(name)
    val overall: Overall = ready.overall.state
    val stopped get() = overall == Overall.STOPPED || overall == Overall.SHUTTING_DOWN
    fun absent(w: Way) = part(w).code == "NOT_CONFIGURED"
    /** Disconnecting also powers Debian off, so whatever offers it says so. */
    val cut get() = if (absent(Way.DEBIAN)) "Ngắt kết nối" else "Ngắt và tắt Debian"
    val stoppedWords get() = when {
        absent(Way.DEBIAN) -> "AI không vào được máy này nữa."
        ready.debianStopped -> "AI không vào được máy này nữa. Debian đã tắt."
        else -> "AI không vào được máy này nữa. Debian có thể vẫn còn chạy."
    }
    fun off(w: Way) = part(w).state in setOf(PartState.OFF, PartState.NEEDS_OWNER, PartState.FAILED) && !absent(w)
    fun starting(w: Way) = part(w).state == PartState.STARTING
    /** The word for a way that does not work now; empty when it does. */
    fun mark(w: Way) = when {
        absent(w) -> "Chưa cài"
        part(w).state == PartState.STARTING -> "Đang nối"
        part(w).state == PartState.FAILED -> "Bị lỗi"
        w == Way.REMOTE && part(w).state == PartState.NEEDS_OWNER -> "Chưa nối"
        part(w).code == "ADB_CONNECT_REQUIRED" -> "Chưa ghép"
        off(w) -> "Đang tắt"
        else -> ""
    }
    /** The word under every way, always: how it is, or that something is using it now. */
    fun word(w: Way, used: Boolean) = if (stopped) "Đã ngắt" else mark(w).ifEmpty { if (used) "Đang chạy" else "Sẵn sàng" }
    fun why(w: Way): String {
        val p = part(w)
        if (p.state == PartState.STARTING) return "Đường này đang nối, chờ một lát."
        return when (w) {
            Way.REMOTE -> if (p.state == PartState.NEEDS_OWNER) "Chưa liên kết Desktop Commander, nên AI chưa gửi được lệnh từ xa."
                else if (p.state == PartState.OFF) "Đường từ xa đang tắt, nên AI chưa gửi được lệnh vào máy." else "Đường từ xa không mở được."
            Way.SCREEN -> "Quyền Trợ năng đang tắt, nên AI chưa đọc và chạm được màn hình."
            Way.ADB -> when (p.code) {
                "WIFI_UNAVAILABLE" -> "Chưa có Wi-Fi, nên AI chưa chạy được lệnh shell."
                "ADB_CONNECT_REQUIRED" -> "Cần ghép ADB một lần, sau đó app tự nối."
                "WIRELESS_DEBUGGING_OFF", "RESTORE_DENIED", "RESTORE_REJECTED" -> "Gỡ lỗi không dây đang tắt, nên AI chưa chạy được lệnh shell."
                else -> "ADB chưa nối được, nên AI chưa chạy được lệnh shell."
            }
            Way.DEBIAN -> if (absent(w)) "Máy này chưa cài Debian." else if (p.state == PartState.OFF) "Debian đang tắt." else "Debian không khởi động được."
        }
    }
    fun works(w: Way) = when (w) {
        Way.REMOTE -> "Claude và ChatGPT gửi lệnh vào máy qua đường này."
        Way.SCREEN -> "AI đọc nội dung màn hình rồi chạm và gõ thay bạn."
        Way.ADB -> "Nhờ đường này AI chạy được lệnh shell và mở ứng dụng ở màn hình nền."
        Way.DEBIAN -> "Máy Linux chạy ngay trong điện thoại, nơi AI cất tệp và dùng công cụ. Bấm Ngắt sẽ tắt nó cùng mọi việc đang chạy trong đó."
    }
    private fun fix(w: Way): Act = when (w) {
        Way.REMOTE -> if (part(w).state == PartState.NEEDS_OWNER) Act.PAIR else Act.REMOTE_ON
        Way.SCREEN -> Act.ACCESSIBILITY; Way.ADB -> Act.WIRELESS; Way.DEBIAN -> if (absent(w)) Act.PAIR else Act.START_DEBIAN
    }
    /** The way and what is wrong with it. */
    private fun named(w: Way) = NAMES.getValue(w) + mark(w).let { if (it.isEmpty()) "" else " " + it.replaceFirstChar(Char::lowercase) }
    fun way(w: Way, note: String? = null): HomeText = if (mark(w).isNotEmpty()) HomeText(named(w),
            note ?: why(w), if (part(w).state == PartState.STARTING) Act.RECHECK else fix(w), Act.BACK)
        else HomeText(NAMES.getValue(w), note ?: works(w), if (w == Way.DEBIAN) Act.TERMINAL else Act.RECHECK, Act.BACK)

    fun home(doing: List<Doing> = emptyList(), note: String? = null): HomeText {
        val closed = Way.values().filter { off(it) }; val first = doing.firstOrNull()
        return when {
            overall == Overall.SHUTTING_DOWN -> HomeText("Đang ngắt", closing(!absent(Way.DEBIAN)), null)
            overall == Overall.STOPPED -> HomeText("Đã ngắt", note ?: "$stoppedWords Kết nối lại lúc nào cũng được.", Act.RECONNECT)
            first?.job != null -> HomeText(first.title, first.about, Act.STOP_JOB, Act.STEPS)
            first != null -> HomeText(first.title, note ?: first.about, Act.WORK)
            overall == Overall.STARTING -> HomeText("Đang nối", note ?: "Đang khởi động kết nối và môi trường thực thi.", null)
            overall == Overall.RECONNECTING -> HomeText("Đang nối lại", note ?: "Mạng vừa đổi. App đang tự nối lại, bạn không cần làm gì.", null)
            closed.isNotEmpty() -> {
                // What the owner alone can put right comes first; the second button puts the next thing right.
                val order = closed.sortedBy { part(it).state != PartState.NEEDS_OWNER }; val w = order.first(); val rest = order.drop(1)
                fun list(of: List<Way>) = of.map { NAMES.getValue(it) }.let { n -> if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString() + " và " + n.last() }
                HomeText(named(w), note ?: (why(w) + (if (rest.isEmpty()) " Các thành phần còn lại vẫn có trạng thái riêng." else " ${list(rest)} cũng chưa dùng được.")), fix(w), rest.firstOrNull()?.let { fix(it) })
            }
            overall == Overall.WORKING -> HomeText("Đang làm", note ?: "AI đang chạy lệnh trên máy này. Bạn cứ dùng máy bình thường.", Act.WORK)
            overall == Overall.READY -> HomeText("Sẵn sàng", note ?: (if (absent(Way.DEBIAN)) "Hạ tầng Android sẵn sàng. Trạng thái agent được kiểm tra riêng." else "Hạ tầng Android và Debian sẵn sàng. Trạng thái agent được kiểm tra riêng."), if (absent(Way.DEBIAN)) null else Act.TERMINAL)
            else -> HomeText("Đang nối", note ?: "Có thành phần chưa sẵn sàng.", null)
        }
    }
    /** The screen way is called by the permission it stands on, as in Android's own settings. */
    companion object {
        val NAMES = mapOf(Way.REMOTE to "Từ xa", Way.SCREEN to "Trợ năng", Way.ADB to "ADB", Way.DEBIAN to "Debian")
        fun closing(debian: Boolean) = if (debian) "Đang tắt Debian và đóng các đường vào máy." else "Đang đóng các đường vào máy."
    }
}

/** Why something the owner asked for was not done, in one or two plain sentences. */
internal object Failed {
    private val byCode = mapOf(
        "PERMISSION_REQUIRED" to "Android chưa cho app quyền này. Mở Cài đặt để cấp.", "ACCESSIBILITY_DISABLED" to "Trợ năng đang tắt.", "ACCESSIBILITY_UNBOUND" to "Android chưa nối Trợ năng với app.",
        "BUSY" to "Máy đang bận tiến trình khác. Thử lại sau ít giây.", "EXPIRED_BEFORE_START" to "Máy đang bận tiến trình khác. Thử lại sau ít giây.", "EXPIRED_DURING_EXECUTION" to "Chờ quá lâu mà không có trả lời.",
        "ADB_NOT_CONNECTED" to "ADB chưa nối.", "WIFI_UNAVAILABLE" to "Máy chưa vào Wi-Fi.", "PAIRING_UNAVAILABLE" to "Android chưa mở mã ghép nối.", "APP_NOT_LAUNCHABLE" to "Ứng dụng này không mở được.",
        "VM_START_FAILED" to "Debian chưa khởi động được.", "VM_OPEN_FAILED" to "Chưa mở được Terminal.", "INSTALL_FAILED" to "Android không cài được bản này.", "INSTALL_CANCELLED" to "Lần cài đã bị huỷ.",
        "APP_ON_MAIN_SCREEN" to "Ứng dụng này đang mở trên màn hình của bạn.",
        "STATE_MISMATCH" to "Thứ này vừa thay đổi. Mở lại trang rồi thử lại.", "INSTALL_NOT_ALLOWED" to "Android chưa cho app này cài ứng dụng.",
        "NOT_CONFIGURED" to "Máy này chưa cài Debian.", "CONNECTION_LOST" to "Mất kết nối với Debian giữa chừng. Xem lại kết quả rồi hẵng thử lại.", "COMMAND_OUTCOME_UNKNOWN" to "Debian không báo lại kết quả. Xem lại rồi hẵng thử lại.",
        "ECONNREFUSED" to "Debian chưa trả lời.", "EHOSTUNREACH" to "Debian chưa trả lời.", "ETIMEDOUT" to "Debian chưa trả lời.", "GUEST_ROUTE_UNAVAILABLE" to "Debian chưa trả lời.", "AUTH_FAILED" to "Debian không nhận khoá của app.",
        "ENOSPC" to "Hết chỗ trống.", "DEBIAN_REFUSED" to "Debian không làm được việc này.", "EACCES" to "Debian không cho đọc hoặc ghi ở đó.", "EEXIST" to "Ở đó đã có tệp trùng tên.", "ENOENT" to "Tệp này không còn ở đó.")
    fun words(code: String?, behind: String): String {
        fun has(vararg w: String) = w.any { it.lowercase() in behind.lowercase() }
        return "Chưa làm được. " + when {
            has("UnknownHost", "Unable to resolve host", "ENETUNREACH", "NoRouteToHost") -> "Máy đang không có mạng."
            has("SocketTimeout", "timed out") -> "Chờ quá lâu mà không có trả lời."
            has("ConnectException", "SocketException", "SSLException", "SSLHandshake") -> "Máy chủ không trả lời."
            has("No APK") -> "Trong gói này không có tệp APK nào."
            has("Permission denied", "PermissionError") -> "Debian không cho đọc hoặc ghi ở đó."
            has("No space left") -> "Hết chỗ trống."
            has("Invalid APK", "ZipException") -> "Tệp này không phải gói cài đọc được."
            code == "OUTCOME_UNCERTAIN" -> return "App không chắc đã xong chưa. Xem lại kết quả trước khi thử lại."
            else -> byCode[code] ?: ("Mã lỗi: " + (code ?: behind.substringBefore(' ').ifEmpty { "không rõ" }) + ".")
        }
    }
}

/** Why Android did not install a package, from its own message. */
internal fun installWhy(message: String?): String {
    fun has(vararg w: String) = w.any { it in message.orEmpty() }
    return when {
        has("VERSION_DOWNGRADE") -> "Bản này cũ hơn bản trong máy, Android không cho cài đè."
        has("UPDATE_INCOMPATIBLE", "signatures do not match", "SHARED_USER_INCOMPATIBLE") -> "Bản trong máy do người khác ký, Android không cho cài đè. Phải gỡ bản cũ trước."
        has("source permission required") -> "Android chưa cho app này cài ứng dụng."
        has("INSUFFICIENT_STORAGE") -> "Máy không đủ chỗ trống."
        has("NO_MATCHING_ABIS", "OLDER_SDK", "NEWER_SDK", "CPU_ABI_INCOMPATIBLE") -> "Gói này không hợp với máy."
        has("MISSING_SPLIT") -> "Thiếu một phần của gói cài."
        has("INVALID_APK", "PARSE_FAILED") -> "Gói này bị hỏng."
        has("INSTALL_FAILED_ABORTED", "rejected") -> "Bạn đã không cho cài."
        else -> "Android không cài được bản này."
    }
}
