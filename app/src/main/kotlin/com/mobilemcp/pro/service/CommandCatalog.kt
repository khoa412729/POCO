package com.mobilemcp.pro.service

import com.google.gson.JsonObject
import com.mobilemcp.pro.service.CommandQueue.*

/**
 * Where a request waits. IMMEDIATE answers on the socket itself. STATUS answers questions while
 * other work runs. ADB, BACKGROUND and FOREGROUND each run one request at a time.
 */
internal enum class CommandQueue { IMMEDIATE, STATUS, ADB, BACKGROUND, FOREGROUND }

/**
 * One command a client can send. [via] says how: `command` is the request's own command,
 * `capability` and `ui_act` take [op] as their `op` or `action`, `computing` and `connectivity`
 * are capabilities with an `action`, and `job_run` takes it as a step's `action`.
 * [args] maps a name to its type; a trailing `?` marks it optional. [readOnly] is information
 * for the caller and never a condition.
 */
internal class CommandSpec(val via: String, val op: String, val category: String, val readOnly: Boolean,
                           val queue: CommandQueue, val args: Map<String, String>)

/** The only list of commands. Queues, `catalog` and `--discover` are derived from it. */
internal object CommandCatalog {
    private const val STREAM = "music|ring|alarm|notification"
    private const val KEYS = "back|home|recents|notifications|quick_settings"
    private const val PARTS = "[{name,sha256}]"

    /** What a tracked update source can hold. `apk_check`, `apk_reconcile` and `apk_update` may override any of them. */
    val sourceFields = arguments("source? source_type? tag? prerelease:boolean? asset_regex? asset_name? release_title_regex? " +
        "release_notes_regex? version_regex? repo_metadata:boolean? track_only:boolean? disabled:boolean? auto_update:boolean? " +
        "backend:stock|adb|embedded|shizuku?")

    /** `name`, `name:type`, and a trailing `?` for optional. The default type is string. */
    private fun arguments(text: String): Map<String, String> = text.split(' ').filter { it.isNotEmpty() }.associate {
        val optional = it.endsWith("?")
        val (name, type) = (it.removeSuffix("?") + ":string").split(':')
        name to type + if (optional) "?" else ""
    }

    private class Group(val via: String, val category: String, val queue: CommandQueue, val into: MutableList<CommandSpec>) {
        fun read(op: String, args: String = "", queue: CommandQueue = this.queue) = add(op, true, queue, arguments(args))
        fun act(op: String, args: String = "", queue: CommandQueue = this.queue, more: Map<String, String> = emptyMap()) =
            add(op, false, queue, arguments(args) + more)
        private fun add(op: String, readOnly: Boolean, queue: CommandQueue, args: Map<String, String>) {
            into.add(CommandSpec(via, op, category, readOnly, queue, args))
        }
    }

    val commands: List<CommandSpec> = buildList {
        fun group(via: String, category: String, queue: CommandQueue, define: Group.() -> Unit) = Group(via, category, queue, this).define()

        group("command", "runtime", STATUS) {
            read("ping")
            read("core_info")
            read("get_device_info")
            read("ui_apps")
            act("capability", "op", BACKGROUND)
            act("terminal", "op:open|stdin|resize|close rows:integer? cols:integer? data?", IMMEDIATE)
            act("open_fixture", "input_lab:boolean? gesture_lab:boolean? display_id:integer?", FOREGROUND)
        }
        group("command", "jobs", IMMEDIATE) {
            act("job_run", "job_id steps:array budget_ms:integer? title? sender?", FOREGROUND)
            read("job_status", "job_id")
            act("job_cancel", "job_id")
        }
        group("command", "screen", FOREGROUND) {
            for (op in listOf("ui_current", "foreground_package")) read(op, "package? display_id:integer?")
            for (op in listOf("ui_open", "open_app")) act(op, "package display_id:integer? wait_ms:integer?")
            for (op in listOf("ui_observe", "get_ui_tree")) read(op, "package? display_id:integer? include_text:boolean? " +
                "observation_budget:object? page_snapshot? page_offset:integer? page_size:integer?")
            for (op in listOf("ui_screenshot", "screenshot")) read(op, "package snapshot display_id:integer?")
            act("ui_act", "package snapshot action display_id:integer?")
            act("press_key", "key:$KEYS display_id:integer?")
            act("ui_install_apk", "name:filename? sha256:sha256? package?")
        }

        group("ui_act", "screen", FOREGROUND) {
            for (op in listOf("click", "long_click", "scroll_forward", "scroll_backward", "scroll_up", "scroll_down",
                    "scroll_left", "scroll_right", "focus_input", "copy_text")) act(op, "node")
            act("set_text", "node text")
            act("commit_input", "node text")
            act("select_text", "node start:integer end:integer")
            act("input_key", "node key")
            act("ime_search", "node")
            act("tap_xy", "x:number y:number duration:integer?")
            act("long_xy", "x:number y:number duration:integer?")
            act("double_tap_xy", "x:number y:number duration:integer? interval_ms:integer?")
            act("swipe_xy", "x:number y:number end_x:number end_y:number duration:integer?")
            act("pinch_xy", "x:number y:number start_radius:number end_radius:number duration:integer?")
            act("rotate_xy", "x:number y:number radius:number degrees:number duration:integer?")
            act("gesture_paths_xy", "strokes:[{points,start_ms,duration_ms}]")
            for (key in KEYS.split('|')) act(key)
        }
        group("job_run", "jobs", FOREGROUND) {
            act("open", "package display_id:integer? post:object timeout_ms:integer?")
            for (op in listOf("click", "long_click")) act(op, "target:object post:object timeout_ms:integer?")
            act("set_text", "target:object expected_before? text post:object timeout_ms:integer?")
            // Scrolls until post is on screen: the list around target, or without one the largest list.
            for (op in listOf("scroll_forward", "scroll_backward")) act(op, "target:object? post:object timeout_ms:integer?")
            act("back", "post:object timeout_ms:integer?")
            read("assert", "post:object timeout_ms:integer?")
        }

        group("capability", "device", STATUS) {
            read("catalog")
            read("device")
            read("network")
            read("audio_get", "stream:$STREAM")
            act("audio_set", "stream:$STREAM volume:integer expected_before:integer", FOREGROUND)
            act("intent_view", "url package? display_id:integer?", FOREGROUND)
            act("intent_settings", "page package? display_id:integer?", FOREGROUND)
            read("notifications", "package include_text:boolean?", BACKGROUND)
            act("notification_reply", "package key expected_title text", FOREGROUND)
            read("media_list", queue = BACKGROUND)
            act("media_control", "package action:play|pause|next|previous expected_state:integer", FOREGROUND)
        }
        group("capability", "jobs", STATUS) {
            read("jobs")
            read("job_list", "offset:integer? limit:integer?")
        }
        group("capability", "files", BACKGROUND) {
            act("file_begin", "transfer_id name:filename size:integer sha256:sha256")
            act("file_chunk", "transfer_id offset:integer data_b64")
            act("file_finish", "transfer_id")
            read("file_info", "name:filename")
            read("file_read", "name:filename offset:integer length:integer")
            read("file_list")
            act("file_remove", "name:filename sha256:sha256?")
            act("file_share", "name:filename sha256:sha256 mime", FOREGROUND)
            read("tree_list")
            act("tree_import", "source name:filename")
            act("tree_export", "name:filename destination mime")
            act("tree_remove", "name")
            read("image_info", "name:filename")
            read("image_ocr", "name:filename max_edge:integer?")
            act("image_thumbnail", "name:filename output:filename max_edge:integer")
        }
        group("capability", "apps", BACKGROUND) {
            act("apk_install", "name:filename sha256:sha256 package user_action:boolean?")
            act("apk_install_set", "files:$PARTS package user_action:boolean?")
            for (op in listOf("apk_install_embedded", "apk_install_shizuku", "apk_install_adb")) act(op, "files:$PARTS package")
            act("apk_install_archive", "name:filename sha256:sha256 package entries:array? backend:stock|adb|embedded|shizuku? user_action:boolean?")
            act("apk_external_install", "name:filename sha256:sha256 installer_package?")
            read("apk_external_handlers", "name:filename sha256:sha256")
            read("apk_status", "session_id:integer", STATUS)
            read("apk_sessions", queue = STATUS)
            read("apk_install_info", queue = STATUS)
            read("apk_installer_connection", queue = STATUS)
            act("apk_open_confirmation", "session_id:integer")
            act("apk_cancel_session", "session_id:integer")
            read("apk_inspect", "name:filename")
            act("apk_unpack", "name:filename sha256:sha256 prefix:filename entries:array?")
            read("apk_fixture_inspect")
            val release = "source source_type? tag? package? prerelease:boolean? asset_regex? release_title_regex? " +
                "release_notes_regex? version_regex? repo_metadata:boolean?"
            read("apk_release", release)
            read("apk_versions", "source? source_type? package?")
            read("apk_select", "$release asset_name?")
            act("apk_download", "url name:filename sha256? package?")
            read("apk_source_search", "query")
            read("apk_community_config", "package")
        }
        group("capability", "updates", BACKGROUND) {
            act("apk_track", "package source", more = sourceFields - "source")
            act("apk_untrack", "package")
            read("apk_tracked")
            read("apk_export_sources")
            act("apk_import_sources", "name:filename sha256:sha256")
            // Checks also record what they saw, for apk_update_health.
            act("apk_check", "package", more = sourceFields)
            act("apk_check_all")
            act("apk_prepare", "package asset_name? tag? asset_regex? name:filename?")
            act("apk_reconcile", "package name:filename? entries:array? user_action:boolean?", more = sourceFields)
            act("apk_reconcile_all")
            act("apk_update", "package name:filename? entries:array? user_action:boolean?", more = sourceFields)
            read("apk_update_health", "package? stale_release_days:integer? stale_version_days:integer? " +
                "failed_checks_count:integer? filtered_releases_count:integer?")
            act("apk_schedule", "interval_ms:integer? deep:boolean? auto_update:boolean?")
            read("apk_schedule_status", queue = STATUS)
            act("apk_schedule_cancel")
        }
        group("capability", "connection", ADB) {
            read("adb_status", queue = STATUS)
            act("adb_connect", "endpoint? port:integer?")
            act("adb_disconnect")
            read("adb_probe")
            read("embedded_shell_status", queue = STATUS)
            read("embedded_shell_probe")
            // Their queue follows the action below; without one they report status.
            act("connectivity", "action?", BACKGROUND)
            act("computing", "action?", BACKGROUND)
        }

        group("connectivity", "connection", BACKGROUND) {
            read("status", queue = STATUS)
            act("configure", "enabled:boolean")
            act("restore")
            act("guest_restore", "enabled:boolean")
        }
        group("computing", "debian", BACKGROUND) {
            read("status", queue = STATUS)
            act("start")
            act("stop")
            act("authorize")
            act("vm_start", "foreground:boolean? prepare_display:boolean?")
            act("vm_open")
            act("vm_resume", "enabled:boolean")
            act("peer_relay", "enabled:boolean")
            read("node")
            read("diagnostics")
            read("probe")
            act("identity")
            act("configure", "username port:integer fingerprint")
            act("migrate-direct", "host?")
            act("exercise")
            for (op in listOf("exec", "exec-android", "exec-android-tcp")) act(op, "command stdin? wait_ms:integer? direct:boolean?")
            act("pty", "command stdin? wait_ms:integer?")
            for (op in listOf("put", "get")) act(op, "local remote wait_ms:integer?")
        }
    }

    private val index = commands.associateBy { it.via to it.op }
    val capabilities: Set<String> = commands.filter { it.via == "capability" }.map { it.op }.toSet()
    val questions: Set<String> = commands.filter { it.via == "capability" && it.readOnly }.map { it.op }.toSet()

    private fun text(p: JsonObject?, key: String): String? =
        p?.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    /** The queue of one request. Anything not listed still reaches the code that rejects it. */
    fun queue(command: String?, params: JsonObject?): CommandQueue {
        if (command != "capability") return index["command" to command]?.queue ?: FOREGROUND
        val op = text(params, "op")
        if (op != "computing" && op != "connectivity") return index["capability" to op]?.queue ?: BACKGROUND
        val action = if (params?.has("action") == true) text(params, "action") else "status"
        return index[op to action]?.queue ?: BACKGROUND
    }

    /** What `catalog` and `--discover` serve, in the shape Debian uses for its own operations. */
    fun describe(): List<Map<String, Any>> = commands.map {
        mapOf("op" to it.op, "category" to it.category, "read_only" to it.readOnly, "args" to it.args,
            "via" to it.via, "queue" to it.queue.name.lowercase())
    }
}
