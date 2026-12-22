package com.mobilemcp.pro.service

import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.google.gson.JsonObject
import com.mobilemcp.pro.BuildConfig
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode

/** A live observation, independent of whether the app has an Accessibility instance. */
internal object RuntimeHealth {
    fun accessibilityEnabled(c: Context): Boolean {
        val component = ComponentName(c, MobileAccessibilityService::class.java)
        val services = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        return services.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
    }

    fun accessibility(c: Context): JsonObject {
        val enabled = accessibilityEnabled(c)
        val service = MobileAccessibilityService.runtime?.service
        val bound = service != null
        val locked = c.getSystemService(KeyguardManager::class.java).isDeviceLocked
        val window = bound && runCatching {
            service?.rootInActiveWindow?.let { it.recycle(); true } == true
        }.getOrDefault(false)
        return NativeCapabilities.objectOf("enabled" to enabled, "bound" to bound,
            "locked" to locked, "window_available" to window,
            "cached_secondary_displays" to (service?.cachedSecondaryDisplays ?: 0), "generation" to MobileAccessibilityService.generation)
    }

    // Use only before dispatch. A missing binding is not evidence of a disabled service.
    fun missingBinding(c: Context, id: String?) =
        bindingFailure(id, accessibilityEnabled(c))

    fun bindingCode(enabled: Boolean) = (if (enabled) FailureCode.ACCESSIBILITY_UNBOUND else FailureCode.ACCESSIBILITY_DISABLED).name

    fun bindingFailure(id: String?, enabled: Boolean): CommandResponse {
        val code = bindingCode(enabled)
        val message = if (enabled) "Accessibility temporarily unavailable" else
            "Accessibility is disabled. Enable AI Connector in Settings."
        val data = JsonObject().apply {
            addProperty("code",code)
            addProperty("enabled",enabled)
            addProperty("bound",false)
            addProperty("action_dispatched",false)
        }
        return CommandResponse.failure(id,code,message,data)
    }

    fun core(c: Context, runtime: AccessibilityRuntime? = MobileAccessibilityService.runtime) = JsonObject().apply {
        addProperty("agent", "POCO")
        addProperty("version", BuildConfig.VERSION_NAME)
        addProperty("version_code", BuildConfig.VERSION_CODE)
        addProperty("protocol", 2)
        addProperty("android_max_gesture_ms", GestureDescription.getMaxGestureDuration())
        addProperty("android_max_strokes", GestureDescription.getMaxStrokeCount())
        addProperty("native_input", Build.VERSION.SDK_INT >= 33)
        addProperty("input_connection", Build.VERSION.SDK_INT >= 33)
        addProperty("window_screenshot", Build.VERSION.SDK_INT >= 34)
        for (field in listOf("observation_paging", "general_ui", "native_jobs", "native_package_install",
                "application_lifecycle", "device_management", "window_geometry", "verified_edit",
                "projection_pilots_retired")) addProperty(field, true)
        addProperty("ime_search", Build.VERSION.SDK_INT >= 33)
        add("observation_budget",com.google.gson.Gson().toJsonTree(ObservationBudget().fields()))
        runtime?.let {
            addProperty("input_starts",it.inputStarts.get())
            addProperty("input_finishes",it.inputFinishes.get())
            addProperty("input_selection_events",it.inputSelections.get())
            addProperty("native_null_reads",it.nativeNullReads.get())
            addProperty("native_mismatch_reads",it.nativeMismatchReads.get())
            addProperty("native_preflight_failures",it.nativePreflightFailures.get())
            addProperty("native_recovered",it.nativeRecovered.get())
            addProperty("native_dispatches",it.nativeDispatches.get())
            addProperty("native_postread_failures",it.nativePostReadFailures.get())
        }
        val access = accessibility(c)
        add("accessibility", access)
        add("readiness", com.google.gson.Gson().toJsonTree(Readiness.now(c, access).json()))
        val policy = ConnectionForegroundService.policy(c)
        add("listener", NativeCapabilities.objectOf(
            "state" to ConnectionForegroundService.state,
            "start_source" to ConnectionForegroundService.startSource,
            "auto_resume" to policy.enabled, "manually_stopped" to policy.manuallyStopped,
            "resume_allowed" to policy.allowed))
        add("window_capture", CaptureStats.snapshot())
    }

    fun catalog(c: Context): JsonObject {
        val hosts = c.assets.list("terminal").orEmpty().filter { it.startsWith("pty-host-") }
            .map { it.removePrefix("pty-host-") }
        val shell = EmbeddedShell.status()
        val adb = WirelessAdb.status(c).get("connected").asBoolean
        val bound = shell.get("connected").asBoolean
        val access = accessibility(c)
        return NativeCapabilities.objectOf(
            "operations" to CommandCatalog.capabilities.sorted(),
            "commands" to CommandCatalog.describe(),
            "computing" to EmbeddedRdc.status(c),
            "connectivity" to Connectivity.status(c),
            "agent" to "POCO", "version" to BuildConfig.VERSION_NAME, "version_code" to BuildConfig.VERSION_CODE, "protocol" to 2,
            "accessibility" to access, "readiness" to Readiness.now(c, access).json(),
            "tree_granted" to (NativeCapabilities.treeUri(c) != null),
            "notification_access" to NativeCapabilities.accessGranted(c),
            "notification_connected" to (PilotNotificationService.instance != null),
            "network_generation" to NativeNetworkClock.epoch(), "transport" to "authenticated_loopback",
            "local_ai" to "not_configured", "local_ai_bundled" to false,
            "ocr" to "bundled_mlkit_latin", "external_discovery" to "unified_runtime.py --discover",
            "terminal" to mapOf("pty_abis" to hosts, "pty_host_present" to Build.SUPPORTED_ABIS.any { it in hosts },
                "backend" to shell.get("backend").asString, "connected" to bound, "adb_connected" to adb,
                "activation" to if (bound) "connected" else if (adb) "on_demand" else "requires_adb"),
            "jobs" to mapOf("actions" to jobActions, "list" to "job_list", "detail" to "job_status",
                "cancel" to "job_cancel", "run" to "job_run",
                "budget_ms" to JOB_BUDGET_MS,"step_timeout_ms" to STEP_TIMEOUT_MS,
                "idempotency" to "job_id + SHA-256 of plan with sorted keys", "replay_uncertain" to false))
    }
}
