package com.mobilemcp.pro.service

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.google.gson.JsonObject

/** System Terminal owns the VM. POCO owns its isolated display for the connection lifetime. */
internal object VmStartup {
    const val ACTION = "android.virtualization.VM_TERMINAL"
    const val PACKAGE = "com.android.virtualization.terminal"
    @Volatile private var stage = "idle"
    private var launchAt = 0L
    @Volatile private var syncedAdbEndpoint: String? = null
    @Volatile private var stuckTabRecoveries = 0
    @Volatile private var lastRecovery = ""
    @Volatile private var vmState = "unknown"
    // Launches since the guest was last ready, for backoff.
    @Volatile private var launches = 0
    @Volatile private var launchWallAt = 0L
    @Volatile private var serviceWithoutVmSince: Long? = null
    @Volatile private var lastEvent: Pair<String,Long>? = null
    @Volatile private var lastFailure: Pair<String,Long>? = null
    @Volatile private var launchOutcome: String? = null
    @Volatile private var serviceFoundAfterMs: Long? = null
    private const val DISPLAY_KEY = "debian"
    private fun prefs(c: Context) = c.getSharedPreferences("embedded_runtime",Context.MODE_PRIVATE)
    fun setResume(c: Context,enabled: Boolean) {
        prefs(c).edit().putBoolean("vm_resume",enabled).apply()
    }
    fun intent() = Intent(ACTION).setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun status(c: Context) = NativeCapabilities.objectOf("available" to (intent().resolveActivity(c.packageManager)!=null),
        "resume" to prefs(c).getBoolean("vm_resume",false),"launch" to stage,
        "display_id" to ManagedSecondaryDisplay.peekId(c,DISPLAY_KEY), "backend" to "managed_secondary", "stuck_tab_recoveries" to stuckTabRecoveries,
        "last_recovery" to lastRecovery,
        "vm_state" to vmState, "launches_since_ready" to launches,
        "last_terminal_event" to lastEvent?.first, "last_terminal_event_at_ms" to lastEvent?.second,
        "last_terminal_failure" to lastFailure?.first, "last_terminal_failure_at_ms" to lastFailure?.second,
        "launch_outcome" to launchOutcome,
        "terminal_service_found_after_ms" to serviceFoundAfterMs,
        "adb_endpoint_synced" to (syncedAdbEndpoint != null))

    fun resume(c: Context) {
        if (ConnectionForegroundService.policy(c).allowed && prefs(c).getBoolean("vm_resume",false)) {
            try { start(c) } catch (e: Exception) { stage = e.javaClass.simpleName }
        }
    }

    // Avoid launching another Terminal when SSH is already usable or the peer
    // explicitly failed authentication. The guest may need time to forward.
    @Synchronized fun start(c: Context, foreground: Boolean = false, prepareDisplay: Boolean = false): JsonObject {
        if (!ConnectionForegroundService.policy(c).allowed) return status(c)
        // The release command is already running inside this guest. Recreate
        // only its display so it can move the original Terminal task back.
        if (prepareDisplay) {
            require(!foreground)
            ManagedSecondaryDisplay.ensure(c, DISPLAY_KEY)
            return status(c)
        }
        if (foreground) return open(c)
        val probe = NativeCapabilities.objectOf("action" to "probe")
        val previous = EmbeddedRdc.handle(c,probe)
        val error = previous.get("error")?.asString
        if (error == null || error !in setOf("ECONNREFUSED","ECONNRESET","ETIMEDOUT","EPIPE","EHOSTUNREACH","ENETUNREACH","GUEST_ROUTE_UNAVAILABLE")) {
            stage = error ?: if (previous.get("exit_code")?.asInt == 0) "ready" else "probe_failed"
            return previous
        }
        if (!ConnectionForegroundService.policy(c).allowed) return status(c)
        // An SSH outage is not evidence that Android has stopped its VM. Terminal
        // starts a VM for every new window, and a second start fails while one is
        // still running or stopping; start only with evidence that none is left.
        noteEvents(c)
        val now=android.os.SystemClock.elapsedRealtime()
        val evidence=evidence(c)
        val decision=TerminalVm.decide(evidence,now,launchAt,launches,track(evidence,now)).also { vmState=it.state }
        if (!decision.launch) {
            stage = when {
                decision.state in setOf("vm_running","vm_stopping","vm_starting") -> "guest_service_active"
                decision.retryAt > 0 -> "launch_deferred"
                else -> decision.state
            }
            return status(c)
        }
        stage = try {
            val display=ManagedSecondaryDisplay.id(c,DISPLAY_KEY)
            if (display != null && recoverStuckTab(display)) {
                stuckTabRecoveries++
                lastRecovery="terminal_error_tab_closed"
            }
            ManagedSecondaryDisplay.launch(c,DISPLAY_KEY,PACKAGE,launchArgs(replace = evidence?.task != null))
            launched(now)
            "background_requested"
        } catch (e:Exception) { e.javaClass.simpleName }
        return status(c)
    }

    /**
     * The launcher's own intent, so a tap on Terminal's icon can bring this task back rather
     * than open a second window that starts the VM again. Only called with no VM left, so a
     * stale error window is replaced rather than brought back.
     */
    internal fun launchArgs(replace: Boolean): List<String> = buildList {
        add("--activity-exclude-from-recents")
        if (replace) add("--activity-clear-task")
        addAll(listOf("-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER","-n","$PACKAGE/.MainActivity"))
    }

    /** Show the Terminal that owns the VM. Start one only when no VM is left. */
    @Synchronized fun open(c: Context): JsonObject {
        noteEvents(c)
        val now=android.os.SystemClock.elapsedRealtime()
        val evidence=evidence(c)
        val (decision,action)=TerminalVm.open(evidence,now,launchAt,track(evidence,now))
        vmState=decision.state
        val result = try {
            when (action) {
                is TerminalOpen.Start -> {
                    c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(ComponentName(PACKAGE,"$PACKAGE.MainActivity"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                            if (action.replace) Intent.FLAG_ACTIVITY_CLEAR_TASK else 0))
                    launched(now)
                    "terminal_started"
                }
                is TerminalOpen.Show -> {
                    c.getSystemService(ActivityManager::class.java).moveTaskToFront(action.task.id,0)
                    // Seen in the history is not seen on screen: wait for it to be resumed on top.
                    val until=android.os.SystemClock.elapsedRealtime()+2000
                    var shown=false
                    while (!shown && android.os.SystemClock.elapsedRealtime() < until) {
                        shown=TerminalVm.resumedTask(ManagedSecondaryDisplay.shell(c,listOf(
                            "/system/bin/dumpsys","activity","activities")),PACKAGE,0) == action.task.id
                        if (!shown) Thread.sleep(200)
                    }
                    if (shown) "terminal_shown" else "terminal_not_foreground"
                }
                is TerminalOpen.Keep -> action.reason
            }
        } catch (e:Exception) { e.javaClass.simpleName }
        return status(c).apply {
            addProperty("terminal_open",result)
            addProperty("terminal_open_message",openMessage(result))
        }
    }

    /** What the owner reads after asking to open Terminal. */
    internal fun openMessage(result: String): String = when (result) {
        "terminal_shown" -> "Đã đưa Terminal đang chạy lên màn hình chính."
        "terminal_started" -> "Debian đã tắt. Đã mở Terminal để khởi động lại."
        "terminal_not_foreground" -> "Đã yêu cầu đưa Terminal lên nhưng chưa thấy nó ở màn hình chính."
        "terminal_on_background_display" -> "Debian đang chạy trên màn hình nền của POCO. Màn hình này có mật độ điểm ảnh khác màn hình chính. " +
            "Chuyển sang sẽ khiến Android tạo lại cửa sổ Terminal và Terminal tắt Debian, nên POCO giữ nguyên phiên. " +
            "Hãy dùng Debian qua POCO hoặc SSH, hoặc tắt Debian rồi mở lại Terminal."
        "vm_starting" -> "Debian đang khởi động. Hãy thử lại sau ít giây."
        "vm_stopping" -> "Debian đang tắt. Hãy thử lại khi đã tắt hẳn."
        "vm_running" -> "Debian đang chạy nhưng không có cửa sổ Terminal để hiện."
        "vm_state_unknown" -> "Không đọc được trạng thái Debian từ Android (cần Embedded Shell). POCO không mở Terminal để tránh khởi động trùng."
        else -> "Không thực hiện được: $result"
    }

    private fun launched(now: Long) {
        launchAt=now
        launchWallAt=System.currentTimeMillis()
        launchOutcome=null
        launches++
    }

    /** When the service was first seen without a VM, for the stale-record rule. */
    private fun track(e: TerminalVmEvidence?, now: Long): Long? {
        serviceWithoutVmSince = if (e != null && e.service && !e.vm) serviceWithoutVmSince ?: now else null
        return serviceWithoutVmSince
    }

    /** Null when Android's state cannot be read: never a reason to start. */
    private fun evidence(c: Context): TerminalVmEvidence? = runCatching {
        TerminalVmEvidence(
            service = isVmLauncherActive(ManagedSecondaryDisplay.shell(c,listOf(
                "/system/bin/dumpsys","activity","services","$PACKAGE/.VmLauncherService"))),
            vmProcess = TerminalVm.hasVmProcess(ManagedSecondaryDisplay.shell(c,listOf("/system/bin/ps","-A","-o","NAME"))),
            guestLink = hasGuestLink(),
            task = TerminalVm.task(ManagedSecondaryDisplay.shell(c,listOf("/system/bin/dumpsys","activity","activities")),PACKAGE))
    }.getOrNull()

    // Diagnostic only, from Terminal's own log lines: a stop follows every failure, so the
    // newest failure is kept apart and the last launch's outcome is tied to that launch.
    private fun noteEvents(c: Context): List<Pair<String,Long>>? {
        val events=runCatching {
            TerminalVm.events(ManagedSecondaryDisplay.shell(c,listOf("/system/bin/logcat","-d","-v","epoch",
                "-b","main","-b","crash","VmTerminalApp:V","AndroidRuntime:E","*:S")))
        }.getOrNull() ?: return null
        events.lastOrNull()?.let { lastEvent=it }
        events.lastOrNull { it.first in TerminalVm.FAILURES }?.let { lastFailure=it }
        TerminalVm.launchOutcome(events,launchWallAt)?.let { launchOutcome=it }
        return events
    }
    internal fun isVmLauncherActive(raw: String): Boolean {
        val service = raw.lineSequence().dropWhile {
            !(it.contains("ServiceRecord{") && it.contains("$PACKAGE/.VmLauncherService "))
        }.drop(1).takeWhile { !it.contains("ServiceRecord{") }.toList()
        // After Android trims an excluded task it can leave a newly created,
        // started service record with no foreground lifetime and no VM.
        // Missing counter fields on older builds remain inconclusive.
        val foreground = service.any { it.trimStart().startsWith("isForeground=true") }
        val neverStarted = service.any { it.trim() == "startForegroundCount=0" }
        return (foreground || !neverStarted) &&
            service.any { it.trimStart().startsWith("app=ProcessRecord{") } &&
            service.any { it.trimStart().startsWith("startRequested=true") }
    }

    private fun hasGuestLink(): Boolean = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().asSequence().any {
            it.name.startsWith("avf_tap") && it.isUp
        }
    }.getOrDefault(false)

    // Recover only the actual Terminal error tab on our own display. Do not
    // close a healthy terminal, another tab, or an Android consent dialog.
    internal fun isTerminalErrorTitle(title: String): Boolean =
        title.trim().lowercase(java.util.Locale.ROOT) in setOf(
            "web page not available","webpage not available","trang web hiện không khả dụng")
    private fun recoverStuckTab(display: Int): Boolean {
        val runtime=MobileAccessibilityService.runtime ?: return false
        val root=runtime.virtualEditorRoot(PACKAGE,display) ?: return false
        return try {
            val titles=root.findAccessibilityNodeInfosByViewId("$PACKAGE:id/tab_title")
            val closes=root.findAccessibilityNodeInfosByViewId("$PACKAGE:id/tab_close_button")
            try {
                val title=titles.singleOrNull()
                val close=closes.singleOrNull()
                title != null && close != null && title.isVisibleToUser &&
                    isTerminalErrorTitle(title.text?.toString().orEmpty()) &&
                    close.isVisibleToUser && close.isEnabled && close.isClickable &&
                    close.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            } finally {
                titles.forEach { it.recycle() }
                closes.forEach { it.recycle() }
            }
        } finally { root.recycle() }
    }
    @Synchronized fun shutdown(c: Context, host: NodePayload): String {
        val profile = java.io.File(c.noBackupFilesDir,"computing/home/.nova-debian/profile.json")
        if (!profile.isFile) return "not_configured"
        stage = "shutting_down"
        fun call(action: String, command: String? = null): JsonObject =
            RequestDeadline.run(System.currentTimeMillis()+12000) {
                host.invoke(NativeCapabilities.objectOf("action" to action,"command" to command))
            }
        return try {
            val before = call("probe")
            if (before.get("error")?.asString in setOf("ECONNREFUSED","GUEST_ROUTE_UNAVAILABLE","EHOSTUNREACH","ENETUNREACH")) {
                stage = "ssh_unavailable"
                return stage
            }
            if (before.get("exit_code")?.asInt != 0) {
                stage = before.get("error")?.asString ?: "probe_failed"
                return stage
            }
            val result = call("exec","sudo -n systemctl poweroff --no-block")
            val error = result.get("error")?.asString
            if (result.get("exit_code")?.asInt != 0 && error !in setOf("COMMAND_OUTCOME_UNKNOWN","ECONNRESET","EPIPE")) {
                stage = error ?: "poweroff_failed"
                return stage
            }
            val deadline = android.os.SystemClock.elapsedRealtime()+30000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(1000)
                if (call("probe").get("error")?.asString in setOf("ECONNREFUSED","GUEST_ROUTE_UNAVAILABLE","EHOSTUNREACH","ENETUNREACH","ETIMEDOUT")) {
                    stage = "poweroff_ssh_closed"
                    return stage
                }
            }
            stage = "poweroff_not_verified"
            stage
        } catch (e: Exception) { stage = e.javaClass.simpleName; stage }
    }
    // Reuse the enrolled guest SSH transport and its existing ADB key.
    // The native client discovers Android's rotating TLS port; Debian mDNS may see nothing.
    private fun syncAdbEndpoint(c: Context) {
        val adb = WirelessAdb.status(c)
        if (!adb["connected"].asBoolean || !adb["auto_reconnect"].asBoolean) {
            syncedAdbEndpoint = null
            return
        }
        val endpoint = adb.get("local_endpoint")?.takeUnless { it.isJsonNull }?.asString ?: return
        if (endpoint == syncedAdbEndpoint) return
        syncedAdbEndpoint = null
        if (!Regex("""(?:[0-9.]+|\[[0-9A-Za-z:.%_-]+\]):[0-9]{1,5}""").matches(endpoint)) return
        val command = """
            set -eu
            root="${'$'}{XDG_CONFIG_HOME:-${'$'}HOME/.config}"
            cfg="${'$'}root/poco-release"
            if [ ! -d "${'$'}cfg" ]; then cfg="${'$'}root/nova-release"; fi
            test -s "${'$'}cfg/device.serial"
            target='$endpoint'
            if [ "${'$'}(adb -s "${'$'}target" get-state 2>/dev/null || true)" != device ]; then
                timeout 5 adb connect "${'$'}target" >/dev/null
            fi
            test "${'$'}(adb -s "${'$'}target" get-state)" = device
            test "${'$'}(adb -s "${'$'}target" shell getprop ro.serialno | tr -d '\r\n')" = "${'$'}(cat "${'$'}cfg/device.serial")"
            if [ "${'$'}(cat "${'$'}cfg/device.endpoint" 2>/dev/null || true)" = "${'$'}target" ]; then exit 0; fi
            umask 077
            tmp="${'$'}(mktemp "${'$'}cfg/device.endpoint.XXXXXX")"
            printf '%s\n' "${'$'}target" > "${'$'}tmp"
            mv "${'$'}tmp" "${'$'}cfg/device.endpoint"
        """.trimIndent()
        val result = runCatching {
            RequestDeadline.run(System.currentTimeMillis()+12000) {
                EmbeddedRdc.handle(c, NativeCapabilities.objectOf("action" to "exec", "command" to command))
            }
        }.getOrNull()
        if (result?.get("exit_code")?.asInt == 0) syncedAdbEndpoint = endpoint
    }

    @Synchronized fun observe(c: Context) {
        if (!ConnectionForegroundService.policy(c).allowed) return
        EmbeddedRdc.observeShutdownReceipt(c)
        val result = try {
            RequestDeadline.run(System.currentTimeMillis()+10000) {
                EmbeddedRdc.handle(c, NativeCapabilities.objectOf("action" to "probe"))
            }
        } catch(e:Exception) { NativeCapabilities.objectOf("error" to e.javaClass.simpleName) }
        if (ConnectionForegroundService.policy(c).allowed) {
            val error=result.get("error")?.asString
            if(result.get("exit_code")?.asInt==0) {
                stage="ready"
                if (launches > 0 && launchWallAt > 0) {
                    // How close a POCO launch came to Terminal's 30 s service timeout.
                    noteEvents(c)?.firstOrNull { it.first == "terminal_service_found" && it.second >= launchWallAt }
                        ?.let { serviceFoundAfterMs = it.second-launchWallAt }
                }
                launches=0
                serviceWithoutVmSince=null
                vmState="vm_running"
                syncAdbEndpoint(c)
                GuestAdbRestore.observe(c)
                // Closing the last error tab may stop the live VM. Keep the
                // healthy guest and its jobs alive; recover the owned tab only
                // through start() once the system launcher is no longer active.
            }
            else {
                syncedAdbEndpoint = null
                if(error in setOf("ECONNREFUSED","ECONNRESET","ETIMEDOUT","EPIPE","EHOSTUNREACH","ENETUNREACH","GUEST_ROUTE_UNAVAILABLE") &&
                    prefs(c).getBoolean("vm_resume",false)) start(c)
                else stage=error ?: "probe_failed"
            }
        }
    }
    fun close(wait:Boolean=true) {
        ManagedSecondaryDisplay.close(DISPLAY_KEY,wait)
        syncedAdbEndpoint = null
        launchAt=0
        launches=0
        serviceWithoutVmSince=null
        stage = "idle"
    }
}
