package com.mobilemcp.pro.service

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import com.google.gson.JsonObject

/** Runs on the existing recovery worker. No second scheduler or network listener. */
internal object Connectivity {
    private const val WIFI_ADB = "adb_wifi_enabled"
    private fun prefs(c: Context) = c.getSharedPreferences("wireless_adb_connection", Context.MODE_PRIVATE)
    private fun boot(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private fun canWrite(c: Context) = c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
        PackageManager.PERMISSION_GRANTED
    internal fun wireless(c: Context): Boolean? = runCatching {
        Settings.Global.getInt(c.contentResolver, WIFI_ADB) == 1
    }.getOrNull()

    // Wi-Fi transport, and whether such a network is addressed. Android reverts Wireless
    // debugging written while Wi-Fi is still joining; Internet validation is not required,
    // so a hotspot or LAN without Internet is ready once it has an address.
    @Suppress("DEPRECATION")
    private fun wifi(c: Context): Pair<Boolean, Boolean> {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false to false
        val networks = cm.allNetworks.filter {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        return networks.isNotEmpty() to networks.any { cm.getLinkProperties(it)?.linkAddresses?.isNotEmpty() == true }
    }
    private fun phase(c: Context) = prefs(c).getString("restore_phase", null) ?: "none"
    private fun record(c: Context, phase: String) {
        prefs(c).edit().putString("restore_phase", phase).apply()
    }
    private fun request(c: Context, value: Int, success: String): String = try {
        if (Settings.Global.putInt(c.contentResolver, WIFI_ADB, value)) success else "rejected"
    } catch (_: SecurityException) { "denied" }

    @Synchronized fun configure(c: Context, enabled: Boolean) {
        prefs(c).edit().putBoolean("autonomous", enabled).remove("restore_phase").putInt("handled_boot", boot(c))
            .putBoolean("was_wireless", wireless(c) == true).putBoolean("wifi_return", false).apply()
    }

    private fun policy(c: Context): ConnectivityPolicy {
        val p = prefs(c)
        val (wifi, ready) = wifi(c)
        return ConnectivityPolicy(p.getBoolean("autonomous", false), p.getBoolean("reconnect", false),
            wifi, wireless(c), episodeOpen(c),
            EmbeddedShell.status()["connected"].asBoolean, ready)
    }

    // In memory: a restarted POCO may retry at once or confirm one tick later, which is harmless.
    @Volatile private var retryAt = 0L
    @Volatile private var seenOn = false
    private fun episodeOpen(c: Context) = prefs(c).let {
        it.getBoolean("wifi_return", false) || it.getInt("handled_boot", -1) != boot(c) || phase(c) == "rearming"
    }
    // Ends the recovery episode. Keep was_wireless after giving up so a later Wi-Fi return opens a new one.
    private fun closeEpisode(c: Context, on: Boolean) {
        val p = prefs(c)
        p.edit().putInt("handled_boot", boot(c)).putBoolean("wifi_return", false).putInt("restore_attempts", 0)
            .putBoolean("was_wireless", on || p.getBoolean("was_wireless", false)).apply()
    }
    private fun attempts(c: Context) = prefs(c).let {
        if (it.getInt("restore_attempts_boot", -1) == boot(c)) it.getInt("restore_attempts", 0) else 0
    }

    @Synchronized fun prepare(c: Context, explicit: Boolean = false): ConnectivityPolicy {
        val p = prefs(c)
        val state = policy(c)
        if (!state.enabled || !state.pairedReconnect) {
            seenOn = false
            return state
        }
        if (!state.wifi) {
            seenOn = false
            if (p.getBoolean("was_wireless", false) && !p.getBoolean("wifi_return", false))
                p.edit().putBoolean("wifi_return", true).apply()
            return state
        }
        // A reading from before this connection must not confirm the next episode. An explicit
        // restore still writes on a joining network: the owner asked, Android decides.
        if (state.wireless == null || (!state.wifiReady && !explicit)) {
            seenOn = false
            return state
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val confirmed = seenOn && state.wireless == true
        seenOn = state.wireless == true
        val d = state.restoreDecision(phase(c), attempts(c), explicit, now >= retryAt, canWrite(c), confirmed)
        if (!d.request) d.phase?.let { record(c, it) }
        if (d.retryDelayMs > 0) retryAt = now + d.retryDelayMs
        var close = d.close
        if (d.request) {
            val result = request(c, 1, d.phase!!)
            record(c, result)
            if (result == "denied") return state
            if (result == "rejected") close = state.pending
        }
        val wasWireless = p.getBoolean("was_wireless", false)
        when {
            close -> closeEpisode(c, state.wireless == true)
            d.attempts != attempts(c) -> p.edit().putInt("restore_attempts", d.attempts)
                .putInt("restore_attempts_boot", boot(c)).apply()
            !state.pending && state.wireless != wasWireless && ConnectivityPolicy.tracksWireless(phase(c)) ->
                p.edit().putBoolean("was_wireless", state.wireless == true).apply()
        }
        return state
    }

    // Called with the ADB lock held, never during a borrowed stream. A setting
    // write is asynchronous. Give the OS until the next tick to finish stopping
    // the listener. Persist the second half in case POCO itself is replaced.
    @Synchronized fun discoveryTimedOut(c: Context) {
        if (!canWrite(c)) return
        val native = WirelessAdb.status(c)["connected"].asBoolean
        if (!policy(c).shouldRefresh(phase(c), native)) return
        if (!prefs(c).edit().putString("restore_phase", "rearming").commit()) return
        val result = request(c, 0, "rearming")
        if (result != "rearming") record(c, result)
    }

    // Owner delegation for GuestAdbRestore; off by default.
    fun guestRestoreDelegated(c: Context) = prefs(c).getBoolean("guest_restore", false)
    fun guestRestoreApplies(c: Context): Boolean {
        val state = policy(c)
        return state.enabled && state.pairedReconnect && state.wifi && state.wireless == false
    }

    // [fresh]: a local ADB connection authenticated just now. Only that confirms an open episode
    // and closes it early, so the owner turning Wireless debugging off afterwards stays off. A reused
    // manager can still report connected after Wi-Fi loss and proves nothing about a new write.
    @Synchronized fun connected(c: Context, fresh: Boolean) {
        val open = episodeOpen(c)
        if (open && !fresh) return
        // After giving up, only a new local authentication shows that Android kept the setting.
        val phase = phase(c)
        if (phase in setOf("requested", "refresh_requested") || (fresh && phase == ConnectivityPolicy.REVERTED))
            record(c, "verified")
        if (open && phase != "rearming") closeEpisode(c, true)
    }

    @Synchronized fun disconnected(c: Context) {
        record(c, "disconnected")
    }

    fun handle(c: Context, args: JsonObject): JsonObject {
        when (args.get("action")?.asString ?: "status") {
            "configure" -> {
                require(args.get("enabled")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean } == true)
                configure(c, args["enabled"].asBoolean)
            }
            "restore" -> prepare(c, explicit = true)
            "guest_restore" -> {
                require(args.get("enabled")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean } == true)
                // Same monitor as GuestAdbRestore's final decision, so a revocation is never overtaken.
                synchronized(this) {
                    check(prefs(c).edit().putBoolean("guest_restore", args["enabled"].asBoolean).commit())
                }
            }
            "status" -> Unit
            else -> throw IllegalArgumentException("Unknown connectivity action")
        }
        return status(c)
    }

    fun status(c: Context): JsonObject {
        val state = policy(c)
        val pilot = c.getSharedPreferences("local_pilot", Context.MODE_PRIVATE)
        return NativeCapabilities.objectOf(
            "autonomous" to state.enabled, "wifi" to state.wifi, "wifi_ready" to state.wifiReady, "wireless_debugging" to state.wireless,
            "write_secure_settings" to canWrite(c), "restore_pending" to (state.enabled && state.pairedReconnect && (state.pending || phase(c) in setOf("requested", "refresh_requested"))),
            "last_restore" to phase(c), "auto_reconnect" to state.pairedReconnect,
            "embedded_shell" to state.shell, "native_adb" to WirelessAdb.status(c)["connected"].asBoolean,
            "boot_count" to boot(c), "restore_attempts" to attempts(c),
            "guest_restore" to guestRestoreDelegated(c),
            "guest_restore_last" to prefs(c).getString("guest_restore_last", null),
            "bootstrap_event" to pilot.getString("last_bootstrap_event", "unknown"),
            "bootstrap_ms" to pilot.getLong("last_bootstrap_ms", 0))
    }
}
