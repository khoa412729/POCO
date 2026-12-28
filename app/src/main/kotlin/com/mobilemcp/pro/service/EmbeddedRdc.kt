package com.mobilemcp.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.gson.JsonObject
import com.mobilemcp.pro.R
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The existing foreground service owns the official remote CLI and its stdio executor. */
internal object EmbeddedRdc {
    private const val NOTIFICATION = 3011
    private const val CHANNEL = "nova_rdc_pairing"
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var running = false
    private var generation = 0
    private var attachment = 0
    private var requested = false
    private var child: Process? = null
    @Volatile private var payload: NodePayload? = null
    @Volatile private var phase = "stopped"
    @Volatile private var detail = ""
    @Volatile private var missingModule: String? = null
    @Volatile private var lastDiagnosticAt: Long? = null
    @Volatile private var pairing: Uri? = null
    @Volatile private var restarts = 0
    private fun prefs(c: Context) = c.getSharedPreferences("embedded_runtime",Context.MODE_PRIVATE)
    fun enableForOpen(c: Context) {
        val configured = File(c.noBackupFilesDir,"computing/home/.nova-debian/profile.json").isFile
        prefs(c).edit().putBoolean("rdc",true).apply {
            if (configured) putBoolean("vm_resume",true)
        }.apply()
    }
    private fun enabled(c: Context) = prefs(c).getBoolean("rdc",false)
    private fun enrolled(c: Context) = File(c.noBackupFilesDir,"computing/home/.desktop-commander-device/device.json").isFile

    fun status(c: Context) = NativeCapabilities.objectOf(
        "packaged" to NodePayload.available(c), "runtime_ready" to (payload != null),
        "enabled" to enabled(c), "enrollment_present" to enrolled(c),
        "rdc_phase" to phase, "diagnostic" to detail, "diagnostic_module" to missingModule, "diagnostic_at_ms" to lastDiagnosticAt, "pairing_available" to (pairing != null),
        "restarts" to restarts, "execution" to "android_app",
        "active_compute" to (payload?.activeCount() ?: 0),
        "active_remote_processes" to if (phase == "connected") (payload?.remoteProcessCount() ?: 0) else 0,
        "debian_configured" to File(c.noBackupFilesDir,"computing/home/.nova-debian/profile.json").isFile,
        "terminal" to VmStartup.status(c),
        "peer_relay" to PeerRelay.status(c), "native_codex" to NativeCodex.status(c), "native_claude" to NativeClaude.status(c),
        "last_remote_shutdown" to shutdownReceipt(c))

    /** User-requested native CLI authentication readback; does not start a model turn or expose account data. */
    fun nativeAuth(c: Context, agent: String): Boolean? {
        require(agent == "claude" || agent == "codex")
        val host = payload ?: NodePayload.prepare(c.applicationContext)
        val args = if (agent == "claude") arrayOf("auth", "status") else arrayOf("login", "status")
        val child = host.process(File(host.tree, "poco.cjs").path, agent, *args).redirectErrorStream(true).start()
        val read = java.util.concurrent.FutureTask { child.inputStream.bufferedReader().use { it.readText() } }
        Thread(read, "native-auth-read").start()
        try {
            child.outputStream.close()
            if (!child.waitFor(25, TimeUnit.SECONDS)) return null
            val out = read.get(3, TimeUnit.SECONDS)
            return nativeAuthResult(agent, out, child.exitValue())
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }

    /** What clients far away have running here now. */
    fun remoteWork(): List<Work> = if (phase == "connected") payload?.remoteWork().orEmpty() else emptyList()

    // The existing guest observation loop also completes a receipt whose
    // recorded child exited after shutdown or during the first boot probe.
    fun observeShutdownReceipt(c:Context) {
        val expected=prefs(c).getLong("remote_shutdown_requested_ms",0L)
        if(expected>0L)runCatching { payload?.reconcileRemoteShutdown(expected) }
    }
    private fun shutdownReceipt(c: Context): JsonObject? {
        val expected=prefs(c).getLong("remote_shutdown_requested_ms",0L)
        if(expected==0L)return null
        val receipt=runCatching {
            com.google.gson.JsonParser.parseString(
                File(c.noBackupFilesDir,"computing/home/.nova-rdc-shutdown.json").readText()).asJsonObject
        }.getOrNull()
        return receipt?.takeIf { (it.get("requested_at_ms")?.asLong ?: 0L)>=expected }
            ?: NativeCapabilities.objectOf("state" to "unobserved","requested_at_ms" to expected)
    }

    @Synchronized fun attach(c: Context) {
        if (running || !NodePayload.available(c)) return
        running = true
        val app = c.applicationContext
        val id = ++attachment
        phase = "preparing"
        worker.execute {
            try {
                val host = NodePayload.prepare(app)
                val previousShutdown=prefs(app).getLong("remote_shutdown_requested_ms",0L)
                if(previousShutdown>0L) runCatching { host.reconcileRemoteShutdown(previousShutdown) }
                synchronized(this) {
                    if (id != attachment) return@execute
                    payload = host
                    phase = "idle"
                    PeerRelay.attach(app, host)
                    if (enabled(app) && (requested || enrolled(app))) launch(app)
                    requested = false
                }
                // A slow or unavailable guest must never delay the remote CLI.
                Thread({
                    if (payload === host && ConnectionForegroundService.policy(app).allowed) VmStartup.resume(app)
                }, "poco-debian-resume").start()
            } catch (e:Exception) {
                synchronized(this) {
                    if (id == attachment) {
                        detail = e.javaClass.simpleName
                        phase = "prepare_failed"
                    }
                }
            }
        }
    }

    private fun clearPairing(c: Context) {
        pairing = null
        c.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }
    private fun offer(c: Context, url: Uri) {
        if (url.scheme != "https" || url.host?.let { it == "desktopcommander.app" || it.endsWith(".desktopcommander.app") } != true) return
        pairing = url
        phase = "authorization"
        val mgr = c.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(NotificationChannel(CHANNEL,"Remote Desktop Commander",NotificationManager.IMPORTANCE_HIGH))
        val pending = PendingIntent.getActivity(c,NOTIFICATION,Intent(Intent.ACTION_VIEW,url),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message = Notification.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle(c.getString(R.string.app_name)+" · Desktop Commander").setContentText("Chạm để liên kết thiết bị POCO với tài khoản của bạn.")
            .setContentIntent(pending).setAutoCancel(true).build()
        runCatching { mgr.notify(NOTIFICATION,message) }
    }

    @Synchronized private fun launch(c: Context) {
        val host = payload ?: return
        if (!running || !enabled(c) || child != null) return
        val id = ++generation
        phase = "starting"
        detail = ""
        missingModule=null
        lastDiagnosticAt=null
        worker.execute { serve(c,host,id) }
    }

    private fun serve(c: Context,host: NodePayload,id: Int) {
        val start = android.os.SystemClock.elapsedRealtime()
        val path = File(host.tree,"node_modules/@wonderwhy-er/desktop-commander/dist/index.js")
        var process: Process? = null
        try {
            val active = synchronized(this) {
                if (id != generation || !enabled(c) || !running) return
                host.process(path.path,"remote").redirectErrorStream(true).start().also { child = it }
            }
            process = active
            var expectUri = false
            // Never persist CLI output. It may contain the authorization URL or account information.
            active.inputStream.bufferedReader().forEachLine { raw ->
                val line = rdcLogText(raw)
                if (line.isNotEmpty() && !rdcToolTrafficLine(line)) synchronized(this) {
                    if (id == generation) {
                        when {
                            "Verify this device in your browser" in line -> expectUri = true
                            expectUri && line.startsWith("https://") -> {
                                expectUri = false
                                offer(c,Uri.parse(line))
                            }
                            rdcConnectionPhase(line) != null -> {
                                phase = rdcConnectionPhase(line)!!
                                if (phase == "authenticated" || phase == "connected") clearPairing(c)
                                if (phase == "connected") {
                                    detail = ""
                                    missingModule = null
                                    lastDiagnosticAt = null
                                }
                            }
                            "CANNOT LINK EXECUTABLE" in line -> detail = "native_link"
                            isMissingModuleDiagnostic(line) -> {
                                missingModule=missingModuleName(line)
                                detail="missing_module"
                                lastDiagnosticAt=System.currentTimeMillis()
                            }
                            isRdcDnsDiagnostic(line) -> {
                                detail = "dns"
                                missingModule = null
                                lastDiagnosticAt = System.currentTimeMillis()
                            }
                            "Device startup failed" in line -> detail = "startup_failed"
                            "EACCES" in line -> detail = "access_denied"
                        }
                    }
                }
            }
            val rc = active.waitFor()
            synchronized(this) { if (generation == id && detail.isEmpty()) detail = "exit_$rc" }
        } catch(e: Exception) {
            synchronized(this) { if (generation == id) detail = e.javaClass.simpleName }
            process?.destroy()
        } finally {
            synchronized(this) {
                if (child === process) child = null
                if (generation == id) {
                    clearPairing(c)
                    phase = "exited"
                    if (running && enabled(c) && enrolled(c)) {
                        if (android.os.SystemClock.elapsedRealtime() - start > 60000) restarts = 0
                        val delay = minOf(60L,1L shl minOf(restarts++,6))
                        phase = "retry_wait"
                        worker.schedule({ synchronized(this) { if (generation == id) launch(c) } },delay,TimeUnit.SECONDS)
                    }
                }
            }
        }
    }

    @Synchronized private fun halt(c: Context) {
        ++generation
        requested = false
        detail = ""
        clearPairing(c)
        val old = child
        child = null
        old?.destroy()
        if (old != null) Thread {
            if (!old.waitFor(8,TimeUnit.SECONDS)) old.destroyForcibly()
        }.start()
        phase = "stopped"
    }
    fun shutdown(c: Context): String {
        val requestedAt=System.currentTimeMillis()
        prefs(c).edit().putLong("remote_shutdown_requested_ms",requestedAt).commit()
        val old = synchronized(this) {
            running = false
            ++attachment
            child
        }
        val host=payload
        try {
            try { host?.requestRemoteShutdown(requestedAt) }
            finally { synchronized(this) { halt(c) } }
            if (old != null && !old.waitFor(9,TimeUnit.SECONDS)) {
                old.destroyForcibly()
                old.waitFor(2,TimeUnit.SECONDS)
            }
            host?.cancelActive()
            runCatching { host?.reconcileRemoteShutdown(requestedAt) }
            val result=if (host != null) VmStartup.shutdown(c, host) else "runtime_not_ready"
            // Guest poweroff closes outstanding SSH channels. Observe again
            // after that point, rather than declaring a live child absent.
            runCatching { host?.reconcileRemoteShutdown(requestedAt) }
            return result
        } finally {
            try { PeerRelay.detach(); VmStartup.close(); ManagedSecondaryDisplay.closeAll() }
            finally { payload=null }
        }
    }

    @Synchronized fun detach(c: Context) {
        running = false
        ++attachment
        halt(c)
        payload?.hangUp()
        payload = null
        PeerRelay.detach()
        VmStartup.close(false)
        ManagedSecondaryDisplay.closeAll(false)
    }

    /** A short question of the app's own. A client's request goes through [handle] and keeps its own process. */
    fun ask(c: Context,question: JsonObject): JsonObject {
        if (ConnectionForegroundService.policy(c.applicationContext).manuallyStopped)
            return NativeCapabilities.objectOf("error" to "POCO_DISCONNECTED")
        return payload?.ask(question) ?: NativeCapabilities.objectOf("error" to "RUNTIME_NOT_READY","rdc_phase" to phase)
    }

    fun handle(c: Context,p: JsonObject): JsonObject {
        val app = c.applicationContext
        val action = p.get("action")?.asString ?: "status"
        if (action != "status" && ConnectionForegroundService.policy(app).manuallyStopped)
            return NativeCapabilities.objectOf("error" to "POCO_DISCONNECTED")
        when (action) {
            "status" -> Unit
            "start" -> synchronized(this) {
                prefs(app).edit().putBoolean("rdc",true).apply()
                if (payload == null) {
                    requested = true
                    if (phase == "prepare_failed") {
                        running = false
                        attach(app)
                    }
                } else launch(app)
            }
            "stop" -> synchronized(this) {
                prefs(app).edit().putBoolean("rdc",false).apply()
                halt(app)
            }
            "authorize" -> pairing?.let {
                c.startActivity(Intent(Intent.ACTION_VIEW,it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "vm_start" -> return VmStartup.start(app, p.get("foreground")?.asBoolean == true,
                prepareDisplay = p.get("prepare_display")?.asBoolean == true)
            "vm_open" -> return VmStartup.open(app)
            "vm_resume" -> VmStartup.setResume(app,capBoolean(p,"enabled"))
            "peer_relay" -> PeerRelay.setEnabled(app,capBoolean(p,"enabled"))
            else -> {
                val host = payload ?: return NativeCapabilities.objectOf("error" to "RUNTIME_NOT_READY","rdc_phase" to phase)
                return host.invoke(p)
            }
        }
        return status(app)
    }
}


// Capture only a public package-style identifier, not an absolute path,
// command argument, URL, account identifier or raw CLI output.
internal fun missingModuleName(line:String):String? {
    val value=Regex("""Cannot find (?:module|package) ['"]([^'"]+)['"]""").find(line)?.groupValues?.get(1) ?: return null
    return value.takeIf { it.length<=160 && Regex("""(?:@[a-zA-Z0-9_.-]+/)?[a-zA-Z0-9_-][a-zA-Z0-9_.-]*(?:/[a-zA-Z0-9_.-]+)*""").matches(it) && it.split('/').none { part -> part==".." || part=="." } }
}

// Remote tool arguments/results are application data, not CLI lifecycle events.
// The upstream CLI emits the received-call envelope and JSON result on stdout.
// Upstream prefixes every human-readable console line with [HH:mm:ss].
internal fun rdcLogText(line:String):String =
    line.trim().replace(Regex("""^\[\d{2}:\d{2}:\d{2}\]\s*"""), "").trim()

internal fun rdcConnectionPhase(line:String):String? {
    val text=rdcLogText(line).removePrefix("-").trim()
    return when {
        Regex("""^(?:✅\s*)?(?:Device verified|Session restored)$""").matches(text) -> "authenticated"
        Regex("""^(?:✅\s*)?(?:Device ready:|Status: Online|Desktop Commander Remote is connected|Channel subscribed(?: \(recovered after \d+ attempts?\))?)$""").matches(text) -> "connected"
        text.startsWith("Retrying in the background") || text.startsWith("⚠️ Channel closed") ||
            text.startsWith("🔄 Recreating channel") || text.startsWith("⏱️ Channel subscription timed out") -> "reconnecting"
        else -> null
    }
}

internal fun isRdcDnsDiagnostic(line:String):Boolean {
    if (rdcToolTrafficLine(line)) return false
    val text=rdcLogText(line)
    return Regex("""\b(?:getaddrinfo|getnameinfo)\s+(?:ENOTFOUND|EAI_AGAIN)\b""").containsMatchIn(text) &&
        Regex("""^(?:Error:|TypeError:|(?:-\s*)?❌\s*Device startup failed:|\[ERROR\]|\s*cause:|(?:-\s*)?❌\s*Realtime channel is not open:)""").containsMatchIn(text) ||
        Regex("""^(?:code:\s*['"])?(?:ENOTFOUND|EAI_AGAIN)(?:['"],?)?$""").matches(text)
}

internal fun rdcToolTrafficLine(line:String):Boolean {
    val text=rdcLogText(line)
    return text.startsWith("🔧 Received tool call ") ||
        text.startsWith("[DEBUG] Calling MCP tool:") ||
        text.startsWith("✅ Tool call ") ||
        Regex("""^\d{4}-\d{2}-\d{2}T\S+\s+\|\s+[\w.-]+\s+\|\s+Arguments:""").containsMatchIn(text) ||
        ((text.startsWith("{") || text.startsWith("[")) &&
            runCatching { com.google.gson.JsonParser.parseString(text).let { it.isJsonObject || it.isJsonArray } }.getOrDefault(false))
}

// Recognize Node's actual exception/stack code, not a substring of a command.
internal fun isMissingModuleDiagnostic(line:String):Boolean {
    if (rdcToolTrafficLine(line)) return false
    val text=rdcLogText(line)
    return Regex("""^(?:(?:Error(?:\s+\[ERR_MODULE_NOT_FOUND\])?|TypeError):\s*)?Cannot find (?:module|package)\s+['"]""").containsMatchIn(text) ||
        Regex("""^Error\s+\[(?:ERR_)?MODULE_NOT_FOUND\]:""").containsMatchIn(text) ||
        Regex("""^(?:code:\s*['"])?(?:ERR_)?MODULE_NOT_FOUND(?:['"],?)?$""").matches(text)
}

/** Parse only authentication state, never an account identifier, token or CLI output. */
internal fun nativeAuthResult(agent: String, output: String, exit: Int): Boolean? = when (agent) {
    "claude" -> runCatching { com.google.gson.JsonParser.parseString(output.trim()).asJsonObject.get("loggedIn")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean }.getOrNull()
    "codex" -> when {
        exit == 0 && output.contains("Logged in", ignoreCase = true) -> true
        exit != 0 && output.contains("Not logged in", ignoreCase = true) -> false
        else -> null
    }
    else -> null
}
