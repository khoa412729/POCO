package com.mobilemcp.pro.home

import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.Part
import com.mobilemcp.pro.service.PartState

/** Presentation of existing observations. Neither an admission rule nor an inference probe. */
internal object HarnessOverview {
    data class Group(val title: String, val icon: Int, val summary: String, val detail: String, val place: Place)
    fun part(p: Part): String = when (p.state) {
        PartState.READY -> "Sẵn sàng"
        PartState.STARTING -> "Đang nối"
        PartState.NEEDS_OWNER -> "Cần xử lý"
        PartState.FAILED -> "Lỗi"
        PartState.OFF -> when (p.code) {
            "WIFI_UNAVAILABLE" -> "Không có Wi-Fi"
            "NOT_CONFIGURED" -> "Chưa cài"
            "ON_DEMAND" -> "Khi cần"
            else -> "Đang tắt"
        }
    }
    fun peer(p: JsonObject?): String = when {
        p == null -> "Chưa biết"
        !p.yes("enabled") -> "Tắt"
        p.word("state") == "running" -> "Relay đang chạy"
        else -> p.word("state").ifBlank { "Chưa biết" }
    }
    fun native(p: JsonObject?, checked: NativeAuth? = null): String {
        if (p == null) return "Chưa biết"
        if (!p.yes("packaged")) return "Chưa cài"
        if (!p.yes("prepared")) return "Chưa chuẩn bị"
        if (checked != null) return checked.words
        return if (p.yes("login_file_present")) "Có dữ liệu đăng nhập · chưa kiểm tra" else "Chưa thấy dữ liệu đăng nhập"
    }
    fun groups(s: Snapshot): List<Group> {
        val c = s.computing; val p = s.state
        val remote = part(p.part(Way.REMOTE)); val peer = peer(c.getAsJsonObject("peer_relay"))
        val ca = part(p.part("permissions")); val shell = part(p.part("app_shell"))
        val codex = native(c.getAsJsonObject("native_codex"), NativeAuthChecks.last("codex"))
        val claude = native(c.getAsJsonObject("native_claude"), NativeAuthChecks.last("claude"))
        return listOf(
            Group("Kết nối", R.drawable.home_remote, "Desktop Commander · $remote", "PeerBridge: $peer\nRemote Control trong Debian: xem Công cụ", Place.TOOLS),
            Group("Quyền điều khiển", R.drawable.ic_touch, "Trợ năng · " + part(p.part(Way.SCREEN)), "ADB: " + part(p.part(Way.ADB)) + " · Shell: $shell\nThông báo và tệp: $ca", Place.TOOLS),
            Group("Môi trường thực thi", R.drawable.home_debian, "Android native · " + (if (c.yes("runtime_ready")) "Runtime đã chuẩn bị" else "Chưa xác minh"), "Debian: " + part(p.part(Way.DEBIAN)), Place.TOOLS),
            Group("Agent AI", R.drawable.home_claude, "Claude và Codex", "Claude native: $claude\nCodex native: $codex\nHạn mức và suy luận: chưa kiểm tra", Place.TOOLS)
        )
    }
}
internal data class NativeAuth(val loggedIn: Boolean?, val at: Long) {
    val words: String get() = when (loggedIn) {
        true -> "Đã xác thực CLI"
        false -> "Chưa đăng nhập"
        null -> "Chưa xác minh được"
    } + " · " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(at)
}
/** Session-only readback, not credentials or a quota/model readiness claim. */
internal object NativeAuthChecks {
    private val checks = java.util.concurrent.ConcurrentHashMap<String, NativeAuth>()
    fun last(agent: String) = checks[agent]
    fun record(agent: String, loggedIn: Boolean?) { checks[agent] = NativeAuth(loggedIn, System.currentTimeMillis()) }
}
