package com.mobilemcp.pro.home

import com.google.gson.JsonObject
import com.mobilemcp.pro.service.Overall
import com.mobilemcp.pro.service.Part
import com.mobilemcp.pro.service.PartState
import com.mobilemcp.pro.service.Readiness

/** What the owner can do from the home screen. */
internal enum class Act(val label: String) {
    RECONNECT("Kết nối lại"), TERMINAL("Mở Terminal"), UPDATES("Kiểm tra cập nhật"), STOP_JOB("Dừng việc"), STEPS("Xem các bước"),
    ACCESSIBILITY("Mở cài đặt để bật"), WIRELESS("Mở phần ADB"), REMOTE_ON("Bật lại"), PAIR("Mở phần liên kết"),
    START_DEBIAN("Khởi động Debian"), RECHECK("Kiểm tra lại"), BACK("Quay lại")
}

/** One job as the home screen needs it, read from its receipt. */
internal class JobLine(private val r: JsonObject) {
    private fun word(k: String) = r[k]?.takeIf { it.isJsonPrimitive }?.asString
    private fun number(k: String) = r[k]?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
    val id = word("job_id").orEmpty(); val state = word("state").orEmpty(); val sender = word("sender")
    val total = maxOf(1, number("total").toInt()); val done = number("next_step").toInt().coerceIn(0, total)
    val updated = number("updated_ms"); val elapsed = number("elapsed_ms")
    val named = word("title"); val title = named ?: "Việc $total bước"
    val running get() = state == "RUNNING"; val finished get() = state == "DONE"
    val result: String get() = when (state) {
        "RUNNING" -> "Bước ${minOf(done + 1, total)} trong $total." + (sender?.let { " $it gửi việc này." } ?: "")
        "DONE" -> (if (total > 1) "Xong cả $total bước" else "Xong") + (if (elapsed > 0) " sau ${span(elapsed)}." else ".")
        "OUTCOME_UNCERTAIN" -> "Chưa rõ kết quả ở bước ${minOf(done + 1, total)} trong $total. Hãy xem lại trước khi cho chạy tiếp."
        "CANCELLED" -> "Đã dừng ở bước ${minOf(done + 1, total)} trong $total."
        else -> "Không xong ở bước ${minOf(done + 1, total)} trong $total."
    } + (if (named == null && !running) " AI không gửi tên cho việc này." else "")
    companion object {
        fun span(ms: Long): String { val s = (ms + 500) / 1000; return if (s < 1) "chưa tới 1 giây" else if (s < 60) "$s giây" else "${s / 60} phút" + (if (s % 60 > 0) " ${s % 60} giây" else "") }
    }
}

internal class HomeText(val title: String, val sub: String, val first: Act?, val second: Act? = null)

/** Words for what [Readiness] measured. It concludes nothing of its own. */
internal class HomeState(private val ready: Readiness) {
    private fun part(w: Way): Part = ready.parts.getValue(when (w) { Way.REMOTE -> "remote_access"; Way.SCREEN -> "screen"; Way.ADB -> "adb"; Way.DEBIAN -> "debian" })
    val overall: Overall = ready.overall.state
    val stopped get() = overall == Overall.STOPPED || overall == Overall.SHUTTING_DOWN
    private fun absent(w: Way) = part(w).code == "NOT_CONFIGURED"
    fun off(w: Way) = part(w).state in setOf(PartState.OFF, PartState.NEEDS_OWNER, PartState.FAILED) && !absent(w)
    /** The word under a way that does not work now; empty when it does. */
    fun mark(w: Way) = when {
        absent(w) -> "Chưa cài"
        part(w).state == PartState.STARTING -> "Đang nối"
        part(w).state == PartState.FAILED -> "Bị lỗi"
        off(w) -> "Đang tắt"
        else -> ""
    }
    private fun why(w: Way): String {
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
    private fun works(w: Way) = when (w) {
        Way.REMOTE -> "Claude và ChatGPT gửi lệnh vào máy qua đường này."
        Way.SCREEN -> "AI đọc nội dung màn hình rồi chạm và gõ thay bạn."
        Way.ADB -> "Nhờ đường này AI chạy được lệnh shell và mở ứng dụng ở màn hình nền."
        Way.DEBIAN -> "Máy Linux chạy ngay trong điện thoại, nơi AI cất tệp và dùng công cụ."
    }
    private fun fix(w: Way): Act = when (w) {
        Way.REMOTE -> if (part(w).state == PartState.NEEDS_OWNER) Act.PAIR else Act.REMOTE_ON
        Way.SCREEN -> Act.ACCESSIBILITY; Way.ADB -> Act.WIRELESS; Way.DEBIAN -> if (absent(w)) Act.PAIR else Act.START_DEBIAN
    }
    fun way(w: Way, note: String? = null): HomeText = if (off(w) || mark(w).isNotEmpty()) HomeText(if (mark(w).isEmpty()) NAMES.getValue(w) else NAMES.getValue(w) + " " + mark(w).replaceFirstChar(Char::lowercase),
            note ?: why(w), if (part(w).state == PartState.STARTING) Act.RECHECK else fix(w), Act.BACK)
        else HomeText(NAMES.getValue(w), note ?: works(w), if (w == Way.DEBIAN) Act.TERMINAL else Act.RECHECK, Act.BACK)

    fun home(running: JobLine?, note: String? = null): HomeText {
        val closed = Way.values().filter { off(it) }
        return when {
            overall == Overall.SHUTTING_DOWN -> HomeText("Đang ngắt", "Đang đóng các đường vào máy.", null)
            overall == Overall.STOPPED -> HomeText("Đã ngắt", note ?: "AI không vào được máy này nữa. Kết nối lại lúc nào cũng được.", Act.RECONNECT)
            running != null -> HomeText(running.named ?: "Đang làm", running.result, Act.STOP_JOB, Act.STEPS)
            overall == Overall.STARTING -> HomeText("Đang nối", note ?: "Đang mở các đường vào máy.", Act.TERMINAL, Act.UPDATES)
            overall == Overall.RECONNECTING -> HomeText("Đang nối lại", note ?: "Mạng vừa đổi. App đang tự nối lại, bạn không cần làm gì.", Act.TERMINAL, Act.UPDATES)
            closed.isNotEmpty() -> {
                val owner = closed.firstOrNull { part(it).state == PartState.NEEDS_OWNER }; val w = owner ?: closed.first(); val left = Way.values().size - closed.size
                HomeText(if (owner != null) "Cần bạn" else if (closed.size == 1) "Thiếu " + NAMES.getValue(w) else "Thiếu ${closed.size} đường",
                    note ?: (why(w) + (if (closed.size == 1) " Ba đường còn lại vẫn thông." else if (left > 0) " Còn $left đường thông." else "")), fix(w), Act.UPDATES)
            }
            overall == Overall.WORKING -> HomeText("Đang làm", note ?: "AI đang chạy lệnh trên máy này. Bạn cứ dùng máy bình thường.", Act.TERMINAL, Act.UPDATES)
            overall == Overall.READY -> HomeText("Sẵn sàng", note ?: ((if (absent(Way.DEBIAN)) "AI vào được máy qua ba đường." else "AI vào được máy qua cả bốn đường.") + " Chưa có việc nào đang chạy."), Act.TERMINAL, Act.UPDATES)
            else -> HomeText("Đang nối", note ?: "Có đường chưa nối xong.", Act.TERMINAL, Act.UPDATES)
        }
    }
    companion object { val NAMES = mapOf(Way.REMOTE to "Từ xa", Way.SCREEN to "Màn hình", Way.ADB to "ADB", Way.DEBIAN to "Debian") }
}
