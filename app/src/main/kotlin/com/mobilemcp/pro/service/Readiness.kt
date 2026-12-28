package com.mobilemcp.pro.service

import android.content.Context
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.FailureCode

/** What one part of POCO can do now. NEEDS_OWNER waits for something only the owner can do on the phone. */
internal enum class PartState { READY, STARTING, OFF, NEEDS_OWNER, FAILED }
/** [code] is the reason when a part is not ready, or a note about a ready one. */
internal class Part(val state: PartState, val code: String? = null, val more: Map<String, Any> = emptyMap())
internal enum class Light { GREEN, YELLOW, RED }

/** What the app measured, before anything is concluded from it. */
internal data class Signals(
    val service: String,
    val remotePhase: String = "stopped", val remoteEnabled: Boolean = true, val enrolled: Boolean = true, val diagnostic: String = "",
    val accessibilityEnabled: Boolean = false, val accessibilityBound: Boolean = false,
    // Null when nobody asked: looking for a window costs a call to Android.
    val locked: Boolean? = null, val window: Boolean? = null,
    val adb: Boolean = false, val adbRemembered: Boolean = true, val adbRecovering: Boolean = false,
    val wifi: Boolean = true, val wirelessDebugging: Boolean = true, val restore: String = "none", val shell: Boolean = false,
    val debianConfigured: Boolean = false, val debian: String = "idle",
    // How the last disconnect ended Debian. Empty while connected.
    val debianStop: String = "",
    val jobs: Int = 0, val compute: Int = 0, val remoteProcesses: Int = 0,
    val sharedFolder: Boolean = false, val notifications: Boolean = false)

internal enum class Overall(val title: String) {
    SHUTTING_DOWN("Shutting Down"), STOPPED("Stopped"), STARTING("Starting"), RECONNECTING("Reconnecting"),
    WORKING("Working"), READY("Ready"), PARTIALLY_CONNECTED("Partially Connected")
}
internal class Headline(val state: Overall, val light: Light) { val title get() = state.title }

/**
 * The one report on what works now. The home screen, the notification, `catalog`, `core_info` and
 * the Debian runtime read it, so a title, its light and an answer to a client cannot disagree.
 * It only describes; no command is held back because of it.
 */
internal class Readiness(private val s: Signals) {
    val debianStopped get() = s.debianStop == "poweroff_ssh_closed"
    val parts: Map<String, Part> = linkedMapOf(
        "remote_access" to remoteAccess(), "screen" to screen(s.accessibilityEnabled, s.accessibilityBound, s.locked, s.window),
        "adb" to adb(), "app_shell" to appShell(), "debian" to debian(), "jobs" to jobs(), "permissions" to permissions())
    private fun ready(name: String) = parts.getValue(name).state == PartState.READY
    private val running = s.service == "RUNNING"
    private val everything = running && ready("remote_access") && ready("screen") && ready("adb") && (!s.debianConfigured || ready("debian"))

    val overall: Headline = run {
        val state = when {
            s.service == "SHUTTING_DOWN" -> Overall.SHUTTING_DOWN
            s.service == "STOPPED" -> Overall.STOPPED
            s.service == "STARTING" || s.remotePhase in STARTING_PHASES -> Overall.STARTING
            s.remotePhase in RECONNECTING_PHASES -> Overall.RECONNECTING
            s.jobs + s.compute + s.remoteProcesses > 0 -> Overall.WORKING
            everything -> Overall.READY
            else -> Overall.PARTIALLY_CONNECTED
        }
        Headline(state, when {
            state == Overall.SHUTTING_DOWN || state == Overall.STOPPED || s.service == "ERROR" -> Light.RED
            everything -> Light.GREEN
            else -> Light.YELLOW
        })
    }

    val detail: String = run {
        val android = if (running && s.accessibilityBound) "ready"
            else if (!s.accessibilityEnabled) "accessibility permission required" else s.service.lowercase()
        "RDC: ${s.remotePhase} · Android: $android / ADB: " + (if (s.adb) "ready" else "offline") +
            " · Debian: " + (if (s.debianConfigured) s.debian else "not configured") +
            (if (s.jobs > 0) " · ${s.jobs} native job(s)" else "") +
            (if (s.compute > 0) " · ${s.compute} compute operation(s)" else "") +
            (if (s.remoteProcesses > 0) " · ${s.remoteProcesses} remote process(es)" else "") +
            (if (s.diagnostic.isNotBlank()) " · " + s.diagnostic else "")
    }

    fun json(): Map<String, Any> = mapOf("state" to overall.state.name, "title" to overall.title,
        "light" to overall.light.name.lowercase(), "parts" to parts.mapValues { (_, p) ->
            mapOf("state" to p.state.name.lowercase()) + (p.code?.let { mapOf("code" to it) } ?: emptyMap()) + p.more
        })

    private fun remoteAccess(): Part = s.remotePhase.let { phase -> when {
        phase == "connected" -> Part(PartState.READY)
        phase == "authorization" -> Part(PartState.NEEDS_OWNER, "AUTHORIZATION_REQUIRED")
        phase in STARTING_PHASES || phase in RECONNECTING_PHASES -> Part(PartState.STARTING, phase.uppercase())
        !s.remoteEnabled -> Part(PartState.OFF, "REMOTE_ACCESS_OFF")
        !s.enrolled -> Part(PartState.NEEDS_OWNER, "NOT_ENROLLED")
        phase in OFF_PHASES -> Part(PartState.OFF, phase.uppercase())
        else -> Part(PartState.FAILED, phase.uppercase())
    } }
    private fun adb() = when {
        s.adb -> Part(PartState.READY)
        !s.wifi -> Part(PartState.OFF, FailureCode.WIFI_UNAVAILABLE.name)
        !s.adbRemembered -> Part(PartState.NEEDS_OWNER, "ADB_CONNECT_REQUIRED")
        !s.wirelessDebugging && s.restore in setOf("denied", "rejected") -> Part(PartState.NEEDS_OWNER, "RESTORE_" + s.restore.uppercase())
        s.adbRecovering -> Part(PartState.STARTING, "ADB_RECONNECTING")
        !s.wirelessDebugging -> Part(PartState.NEEDS_OWNER, "WIRELESS_DEBUGGING_OFF")
        else -> Part(PartState.FAILED, FailureCode.ADB_NOT_CONNECTED.name)
    }
    private fun appShell() = when {
        s.shell -> Part(PartState.READY)
        // POCO starts it over ADB when a command needs it.
        s.adb -> Part(PartState.OFF, "ON_DEMAND")
        else -> Part(PartState.OFF, "ADB_REQUIRED")
    }
    private fun debian() = when {
        !s.debianConfigured -> Part(PartState.OFF, "NOT_CONFIGURED")
        s.debian == "ready" -> Part(PartState.READY)
        s.debian in setOf("background_requested", "guest_service_active", "launch_deferred") -> Part(PartState.STARTING, s.debian.uppercase())
        // Asked while remote access is still unpacking the runtime that reaches Debian.
        s.debian == "RUNTIME_NOT_READY" && remoteAccess().state == PartState.STARTING -> Part(PartState.STARTING, s.debian)
        s.debian in setOf("idle", "shutting_down", "poweroff_ssh_closed") -> Part(PartState.OFF, s.debian.uppercase())
        else -> Part(PartState.FAILED, stateCode(s.debian) ?: FailureCode.VM_START_FAILED.name)
    }
    private fun jobs() = if (s.service in setOf("STOPPED", "SHUTTING_DOWN")) Part(PartState.OFF, s.service)
        else Part(PartState.READY, if (s.jobs > 0) "ACTIVE" else null, mapOf("active" to s.jobs))
    private fun permissions(): Part {
        val missing = listOfNotNull("shared_folder".takeUnless { s.sharedFolder }, "notification_access".takeUnless { s.notifications })
        return if (missing.isEmpty()) Part(PartState.READY)
            else Part(PartState.NEEDS_OWNER, FailureCode.PERMISSION_REQUIRED.name, mapOf("missing" to missing))
    }

    companion object {
        private val STARTING_PHASES = setOf("preparing", "starting", "authenticated")
        private val RECONNECTING_PHASES = setOf("reconnecting", "retry_wait")
        private val OFF_PHASES = setOf("stopped", "idle")
        val REMOTE_PHASES = STARTING_PHASES + RECONNECTING_PHASES + OFF_PHASES +
            setOf("connected", "authorization", "prepare_failed", "exited")
        val DEBIAN_STAGES = setOf("ready", "background_requested", "guest_service_active", "launch_deferred", "idle", "shutting_down",
            "poweroff_ssh_closed", "probe_failed", "ssh_unavailable", "poweroff_failed", "poweroff_not_verified")

        /** A bound service can be asked for the screen; a locked phone or a missing window is a note, not a fault. */
        fun screen(enabled: Boolean, bound: Boolean, locked: Boolean?, window: Boolean?) = when {
            !enabled || !bound -> Part(if (enabled) PartState.STARTING else PartState.NEEDS_OWNER, RuntimeHealth.bindingCode(enabled))
            locked == true -> Part(PartState.READY, "DEVICE_LOCKED")
            window == false -> Part(PartState.READY, FailureCode.WINDOW_UNAVAILABLE.name)
            else -> Part(PartState.READY)
        }

        /** [access] is a live look at the screen; without it only the service itself is reported. */
        fun now(c: Context, access: JsonObject? = null, computing: JsonObject? = null): Readiness {
            val rdc = computing ?: EmbeddedRdc.status(c)
            val adb = WirelessAdb.status(c)
            val link = Connectivity.status(c)
            fun JsonObject.yes(k: String) = get(k).asBoolean
            return Readiness(Signals(
                service = ConnectionForegroundService.state,
                remotePhase = rdc["rdc_phase"].asString, remoteEnabled = rdc.yes("enabled"), enrolled = rdc.yes("enrollment_present"),
                diagnostic = rdc["diagnostic"].asString,
                accessibilityEnabled = RuntimeHealth.accessibilityEnabled(c), accessibilityBound = MobileAccessibilityService.isRunning,
                locked = access?.yes("locked"), window = access?.yes("window_available"),
                adb = adb.yes("connected"), adbRemembered = link.yes("auto_reconnect"),
                adbRecovering = adb.yes("recovery_pending") || link.yes("restore_pending"),
                wifi = link.yes("wifi"), wirelessDebugging = link.yes("wireless_debugging"), restore = link["last_restore"].asString,
                shell = link.yes("embedded_shell"),
                debianConfigured = rdc.yes("debian_configured"), debian = rdc.getAsJsonObject("terminal")["launch"].asString,
                debianStop = ConnectionForegroundService.debianStop(c),
                jobs = NativeJobEngine.get(c).activeCount(), compute = rdc["active_compute"].asInt,
                remoteProcesses = rdc["active_remote_processes"].asInt,
                sharedFolder = NativeCapabilities.treeUri(c) != null, notifications = NativeCapabilities.accessGranted(c)))
        }
    }
}
