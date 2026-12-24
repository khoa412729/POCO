package com.mobilemcp.pro.service

import android.content.Context
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandRequest

/** Where a piece of work happens. */
internal enum class Where(val label: String) {
    SCREEN("Trên màn hình"), SHELL("Shell qua ADB"), DEBIAN("Trong Debian"), PHONE("Trong app"), NETWORK("Qua mạng")
}

/** One thing this phone is doing or has done, in the owner's words. [doing] is what it is busy with right now, [names] the programs behind the words. */
internal class Work(val title: String, val where: Where, @Volatile var since: Long, val from: String? = null, val doing: String? = null, val names: List<String> = emptyList()) {
    @Volatile var until = 0L
    @Volatile var fine = true
    @Volatile var times = 1
}

/**
 * What the AI is having this phone do, for the owner's own screen: the home screen, the list of
 * work and the notification read it. It only watches; no request waits for it or is refused by it.
 * Kept in memory and without any text, address, file name or command line.
 */
internal object LiveWork {
    private const val KEPT = 40
    private const val HOLD_MS = 1500L
    private const val SAME_MS = 90_000L
    private val current = LinkedHashSet<Work>()
    private val past = ArrayDeque<Work>()
    /** What Debian reported about itself, and when. */
    @Volatile private var guest: Pair<Long, List<Work>> = 0L to emptyList()
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun begin(c: Context, r: CommandRequest): Work? {
        val (title, where) = runCatching { WorkWords.of(r.command, r.params ?: JsonObject()) { app(c, it) } }.getOrNull() ?: return null
        return begin(title, where)
    }
    fun begin(title: String, where: Where) = Work(title, where, System.currentTimeMillis()).also { synchronized(this) { current.add(it) } }

    /** The same thing done again and again stays one line: its last run, and how many there were. */
    fun end(w: Work?, fine: Boolean, now: Long = System.currentTimeMillis()) = synchronized(this) { if (w != null && current.remove(w)) over(w, fine, now) }
    private fun over(w: Work, fine: Boolean, now: Long) {
        val same = past.firstOrNull { it.title == w.title && it.where == w.where && w.since - it.until < SAME_MS }
        if (same == null) { w.until = now; w.fine = fine; past.addFirst(w); while (past.size > KEPT) past.removeLast(); return }
        same.since = w.since; same.until = now; same.fine = fine; same.times++; past.remove(same); past.addFirst(same)
    }

    /** Under way now. A quick command stays for a moment, so the owner can read what flew by. */
    fun now(now: Long = System.currentTimeMillis()): List<Work> = synchronized(this) {
        val live = current.toList()
        live + past.filter { p -> now - p.until < HOLD_MS && live.none { it.title == p.title && it.where == p.where } }
    }
    fun recent(now: Long = System.currentTimeMillis()): List<Work> = synchronized(this) { past.filter { now - it.until >= HOLD_MS } }

    /** The owner clears what is over. What is under way stays. */
    fun forget() = synchronized(this) { past.clear() }

    fun guestSeen(work: List<Work>) { guest = System.currentTimeMillis() to work }
    /** Debian is asked every ten seconds; an answer older than half a minute says nothing about now. */
    fun guest(now: Long = System.currentTimeMillis()) = guest.takeIf { now - it.first < 30_000 }?.second.orEmpty()

    /** Everything but the jobs: commands to the phone, what came in from afar, and Debian's own programs. */
    fun all(remote: List<Work>, now: Long = System.currentTimeMillis()): List<Work> { remoteSeen(remote, now); return join(now(now), remote, guest(now)) }
    private var afar = emptyList<Work>()
    /** What came in from afar and is no longer there has ended. How it ended is known only to who sent it. */
    internal fun remoteSeen(remote: List<Work>, now: Long) = synchronized(this) {
        for (w in afar) if (remote.none { it.since == w.since && it.names == w.names }) over(w, true, now)
        afar = remote
    }
    internal fun join(here: List<Work>, remote: List<Work>, guest: List<Work>): List<Work> {
        // One command from afar shows up three times: as its own process, as the shell it opened and in Debian's list.
        val shell = remote.any { it.where == Where.SHELL }; val inside = remote.filter { it.where == Where.DEBIAN }
        return here.filter { !(shell && it.where == Where.SHELL) } + remote + guest.filter { g -> inside.none { it.title == g.title || g.names.any { n -> n in it.names } } }
    }

    fun app(c: Context, pkg: String): String = names.getOrPut(pkg) {
        runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg.substringAfterLast('.')).take(40)
    }
}

/** Plain Vietnamese for each command. Commands that only ask how things are have no words. */
internal object WorkWords {
    private val TOUCH = mapOf("click" to "Chạm", "long_click" to "Nhấn giữ", "tap_xy" to "Chạm", "long_xy" to "Nhấn giữ", "double_tap_xy" to "Chạm hai lần",
        "set_text" to "Gõ chữ", "commit_input" to "Gõ chữ", "input_key" to "Gõ phím", "ime_search" to "Tìm kiếm", "select_text" to "Chọn chữ", "copy_text" to "Chép chữ",
        "focus_input" to "Chọn ô nhập", "swipe_xy" to "Vuốt", "pinch_xy" to "Phóng to", "rotate_xy" to "Xoay", "gesture_paths_xy" to "Vẽ cử chỉ")
    private val KEYS = mapOf("back" to "Quay lại", "home" to "Trang chủ", "recents" to "Ứng dụng gần đây", "notifications" to "Bảng thông báo", "quick_settings" to "Bảng điều khiển")
    /** The steps a job is made of. */
    val STEPS = mapOf("open" to "Mở ứng dụng", "click" to "Chạm", "long_click" to "Nhấn giữ", "set_text" to "Gõ chữ",
        "scroll_forward" to "Cuộn", "scroll_backward" to "Cuộn ngược", "back" to "Quay lại", "assert" to "Kiểm tra màn hình")
    private val PROGRAMS = mapOf("claude" to "Claude Code", "codex" to "Codex", "Runner.Worker" to "GitHub dựng app")

    /** What a program is for. The owner reads this first and its name after it. */
    private val MEANS = HashMap<String, String>().apply {
        fun say(means: String, vararg names: String) = names.forEach { this[it] = means }
        say("Dựng ứng dụng", "gradle", "gradlew"); say("Đẩy mã lên GitHub", "git push"); say("Tải mã từ GitHub", "git pull", "git fetch", "git clone"); say("Lưu thay đổi mã", "git commit"); say("Làm việc với mã nguồn", "git"); say("Làm việc với GitHub", "gh")
        say("Cài hoặc chạy gói Node", "npm", "npx", "pnpm", "yarn"); say("Cài gói Python", "pip", "pip3", "uv"); say("Cài phần mềm Debian", "apt", "apt-get", "dpkg"); say("Biên dịch chương trình", "cargo", "rustc", "make", "ninja", "cmake", "go")
        say("Chép tệp", "rsync", "scp"); say("Tải từ mạng", "curl", "wget"); say("Xử lý âm thanh hoặc video", "ffmpeg"); say("Đọc chữ trong ảnh", "tesseract"); say("Nén hoặc giải nén tệp", "tar", "zip", "unzip", "gzip", "xz")
        say("Gửi lệnh ADB", "adb"); say("Vào máy qua SSH", "ssh"); say("Quản lý dịch vụ Debian", "systemctl"); say("Chờ", "sleep")
        say("Cài ứng dụng", "pm install", "adb install"); say("Mở màn hình ứng dụng", "am start"); say("Đổi cài đặt Android", "settings put"); say("Xem tình trạng Android", "dumpsys", "getprop", "settings", "logcat", "pm"); say("Chạm hoặc gõ", "input"); say("Chụp màn hình", "screencap")
        say("Sắp xếp tệp", "cp", "mv", "rm", "mkdir", "touch", "chmod", "ln"); say(LOOK, "ls", "cat", "head", "tail", "grep", "rg", "find", "sed", "awk", "wc", "stat", "du", "jq", "diff", "sort", "uniq", "sha256sum"); say("Xem tình trạng máy", "ps", "top", "free", "uptime", "df", "uname")
    }
    private const val LOOK = "Xem tệp"
    private fun means(name: String) = MEANS[name] ?: MEANS[name.substringBefore(' ')]

    fun step(action: String?) = action?.let { STEPS[it] ?: it }
    /** Programs in the owner's words: what they are for, else their own names. Reading files along the way is not what a command is about. */
    fun programs(names: List<String>): String = names.singleOrNull()?.let { PROGRAMS[it] } ?: names.mapNotNull(::means).let { m -> m.firstOrNull { it != LOOK } ?: m.firstOrNull().takeIf { m.size == names.size } }
        ?: if (names.isEmpty()) "Chạy lệnh" else "Chạy " + names.joinToString(", ")
    /** The programs' own names, where the words above do not already say them. */
    fun tools(names: List<String>): String? = names.joinToString(", ").takeIf { it.isNotEmpty() && names.none { n -> n in PROGRAMS } && it !in programs(names) }
    fun work(names: List<String>, where: Where, since: Long, from: String? = null, doing: String? = null) = Work(programs(names), where, since, from, doing?.let { programs(listOf(it)) }, names)

    fun of(command: String, p: JsonObject, app: (String) -> String): Pair<String, Where>? {
        fun text(k: String) = p[k]?.takeIf { it.isJsonPrimitive }?.asString
        val name = text("package")?.takeIf { it.isNotBlank() }?.let(app); val within = name?.let { " trong $it" }.orEmpty(); val named = name?.let { " $it" }.orEmpty()
        return when (command) {
            "ui_open", "open_app" -> "Mở" + (named.ifEmpty { " ứng dụng" }) to Where.SCREEN
            "ui_observe", "get_ui_tree", "ui_current", "foreground_package" -> "Đọc màn hình$named" to Where.SCREEN
            "ui_screenshot", "screenshot" -> "Chụp màn hình$named" to Where.SCREEN
            "ui_act" -> text("action").orEmpty().let { a -> (TOUCH[a] ?: KEYS[a]?.let { "Bấm $it" } ?: if (a.startsWith("scroll")) "Cuộn" else "Thao tác") + within } to Where.SCREEN
            "press_key" -> "Bấm " + (KEYS[text("key")] ?: "phím") to Where.SCREEN
            "ui_install_apk" -> "Cài" + named.ifEmpty { " ứng dụng" } to Where.PHONE
            "capability" -> capability(text("op").orEmpty(), text("action"), name)
            else -> null
        }
    }
    private fun capability(op: String, action: String?, app: String?): Pair<String, Where>? {
        val which = app?.let { " $it" } ?: " ứng dụng"
        return when {
            op == "computing" -> when (action) {
                "exec", "exec-android", "exec-android-tcp", "pty", "exercise" -> "Chạy lệnh trong Debian" to Where.DEBIAN
                "put" -> "Chép tệp vào Debian" to Where.DEBIAN
                "get" -> "Lấy tệp từ Debian" to Where.DEBIAN
                "vm_start" -> "Khởi động Debian" to Where.DEBIAN
                "vm_open" -> "Mở Terminal" to Where.DEBIAN
                "start" -> "Bật đường từ xa" to Where.NETWORK
                "stop" -> "Tắt đường từ xa" to Where.NETWORK
                else -> null
            }
            op == "connectivity" -> if (action == "restore") "Nối lại ADB" to Where.NETWORK else null
            op == "adb_connect" -> "Nối ADB" to Where.NETWORK
            op == "adb_disconnect" -> "Ngắt ADB" to Where.NETWORK
            op == "adb_probe" || op == "embedded_shell_probe" -> "Thử lệnh shell" to Where.SHELL
            op == "audio_set" -> "Chỉnh âm lượng" to Where.PHONE
            op == "intent_view" -> "Mở liên kết" to Where.SCREEN
            op == "intent_settings" -> "Mở Cài đặt Android" to Where.SCREEN
            op == "notifications" -> "Đọc thông báo" + (app?.let { " của $it" }.orEmpty()) to Where.PHONE
            op == "notification_reply" -> "Trả lời thông báo" + (app?.let { " của $it" }.orEmpty()) to Where.PHONE
            op.startsWith("media_") -> (if (op == "media_control") "Điều khiển nhạc" else "Xem nhạc đang phát") to Where.PHONE
            op == "file_remove" -> "Xoá tệp trong app" to Where.PHONE
            op == "file_share" -> "Chia sẻ tệp" to Where.PHONE
            op in setOf("file_begin", "file_chunk", "file_finish") -> "Chép tệp vào app" to Where.PHONE
            op.startsWith("file_") -> "Đọc tệp trong app" to Where.PHONE
            op == "tree_remove" -> "Xoá tệp trong thư mục chung" to Where.PHONE
            op.startsWith("tree_") -> (if (op == "tree_list") "Xem thư mục chung" else "Chép tệp với thư mục chung") to Where.PHONE
            op == "image_ocr" -> "Đọc chữ trong ảnh" to Where.PHONE
            op.startsWith("image_") -> "Xem ảnh" to Where.PHONE
            op.startsWith("apk_install") || op == "apk_external_install" -> "Cài$which" to Where.PHONE
            op == "apk_update" || op == "apk_reconcile" -> "Cập nhật$which" to Where.PHONE
            op == "apk_reconcile_all" -> "Cập nhật mọi ứng dụng" to Where.PHONE
            op == "apk_download" || op == "apk_prepare" -> "Tải$which" to Where.NETWORK
            op == "apk_check" -> "Tìm bản mới của$which" to Where.NETWORK
            op == "apk_check_all" -> "Tìm bản mới cho mọi ứng dụng" to Where.NETWORK
            op == "apk_source_search" -> "Tìm nguồn ứng dụng" to Where.NETWORK
            else -> null
        }
    }
}
