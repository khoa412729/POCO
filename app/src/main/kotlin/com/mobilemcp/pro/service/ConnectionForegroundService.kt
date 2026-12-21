package com.mobilemcp.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.Context
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mobilemcp.pro.MainActivity
import com.mobilemcp.pro.R
import com.mobilemcp.pro.server.WebSocketCommandServer
import android.os.Handler
import android.os.Looper

internal fun explicitForceStop(reason:Int, description:String?, pkg:String):Boolean =
    reason == android.app.ApplicationExitInfo.REASON_USER_REQUESTED &&
        description?.let { it.contains("stop $pkg due to",ignoreCase=true) ||
            it.contains("force stop",ignoreCase=true) } == true

internal data class ResumePolicy(val enabled: Boolean, val manuallyStopped: Boolean) {
    val allowed get() = enabled && !manuallyStopped
}

class ConnectionForegroundService : Service() {

    companion object {
        private const val ENABLED = "resume_server_on_open"
        private const val STOPPED = "server_stopped_by_user"
        private const val LAST_OPEN = "last_explicit_open_ms"
        private const val SOURCE = "resume_source"
        const val ACTION_EXITED = "com.mobilemcp.pro.POCO_EXITED"
        private const val REFRESH = "com.mobilemcp.pro.REFRESH_RESUME"
        @Volatile var startSource = "none"
            private set

        private fun preferences(c: Context) = c.getSharedPreferences("local_pilot", Context.MODE_PRIVATE)
        internal fun policy(c: Context) = preferences(c).let {
            ResumePolicy(it.getBoolean(ENABLED, false), it.getBoolean(STOPPED, false))
        }

        internal fun setResume(c: Context, enabled: Boolean) {
            preferences(c).edit().putBoolean(ENABLED, enabled).apply {
                if (enabled) remove(STOPPED)
            }.apply()
            if (state == "RUNNING" || state == "STARTING") {
                // Update Android's sticky restart mode without rebinding the socket.
                c.startService(Intent(c, ConnectionForegroundService::class.java).setAction(REFRESH))
            } else if (enabled) resumeIfEnabled(c, "preference")
        }

        // HyperOS can rebind an enabled Accessibility/Notification service
        // after force-stop, clearing the package stopped flag. ExitInfo remains
        // evidence of the user's action. Do not confuse task removal or an APK
        // replacement with force-stop; only a new explicit open clears it.
        internal fun observeForceStop(c: Context): Boolean {
            val prefs = preferences(c)
            val lastOpen = prefs.getLong(LAST_OPEN,0L)
            val exits = runCatching {
                c.getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(c.packageName,0,if(lastOpen == 0L) 1 else 16)
            }.getOrDefault(emptyList())
            val forced = exits.any { it.timestamp > lastOpen &&
                it.processName == c.packageName && explicitForceStop(it.reason,it.description,c.packageName) }
            if (forced) prefs.edit().putBoolean(STOPPED,true).commit()
            return forced
        }

        internal fun open(c: Context) {
            if (state == "SHUTTING_DOWN") return
            preferences(c).edit().putBoolean(ENABLED,true).putLong(LAST_OPEN,System.currentTimeMillis()).remove(STOPPED).commit()
            EmbeddedRdc.enableForOpen(c)
            resumeIfEnabled(c,"activity_open")
        }

        internal fun manualStop(c: Context) {
            preferences(c).edit().putBoolean(STOPPED, true).commit()
            if (state == "STOPPED") {
                c.sendBroadcast(Intent(ACTION_EXITED).setPackage(c.packageName))
            } else if (state != "SHUTTING_DOWN") {
                c.startService(Intent(c,ConnectionForegroundService::class.java).setAction(ACTION_STOP))
            }
        }

        internal fun summary(c: Context): Pair<String,String> {
            val rdc = EmbeddedRdc.status(c)
            val phase = rdc["rdc_phase"].asString
            val guest = rdc.getAsJsonObject("terminal")["launch"].asString
            val configured = rdc["debian_configured"].asBoolean
            val androidReady = state == "RUNNING" && MobileAccessibilityService.isRunning
            val adb = WirelessAdb.status(c)["connected"].asBoolean
            val jobs = NativeJobEngine.get(c).activeCount()
            val compute = rdc["active_compute"].asInt
            val remote = rdc["active_remote_processes"].asInt
            val title = when {
                state == "SHUTTING_DOWN" -> "Shutting Down"
                state == "STOPPED" -> "Stopped"
                state == "STARTING" || phase in setOf("preparing","starting","authenticated") -> "Starting"
                phase in setOf("reconnecting","retry_wait") -> "Reconnecting"
                jobs + compute + remote > 0 -> "Working"
                androidReady && phase == "connected" && (!configured || guest == "ready") && adb -> "Ready"
                else -> "Partially Connected"
            }
            val android = if (androidReady) "ready" else if (!RuntimeHealth.accessibilityEnabled(c)) "accessibility permission required" else state.lowercase()
            val detail = "RDC: $phase · Android: $android / ADB: "+(if(adb) "ready" else "offline")+" · Debian: "+(if(configured) guest else "not configured")+
                (if (jobs > 0) " · $jobs native job(s)" else "")+
                (if (compute > 0) " · $compute compute operation(s)" else "")+
                (if (remote > 0) " · $remote remote process(es)" else "")+
                (if (rdc["diagnostic"].asString.isNotBlank()) " · "+rdc["diagnostic"].asString else "")
            return title to detail
        }

        internal fun resumeIfEnabled(context: Context, source: String) {
            if (state == "STARTING" || state == "RUNNING" || state == "SHUTTING_DOWN") return
            val prefs = preferences(context)
            if (observeForceStop(context) || !policy(context).allowed) return
            val token = prefs.getString("token", null) ?: return
            if (!token.matches(Regex("[0-9a-f]{64}"))) return
            try {
                androidx.core.content.ContextCompat.startForegroundService(context,
                    Intent(context, ConnectionForegroundService::class.java).putExtra(SOURCE, source))
            } catch (e: Exception) {
                android.util.Log.w("POCOServer", "Lifecycle resume unavailable: " + e.javaClass.simpleName)
            }
        }
        const val CHANNEL_ID = "mcp_server_channel"
        const val NOTIFICATION_ID = 1001
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_TOKEN = "extra_token"
        private const val ACTION_STOP = "com.mobilemcp.pro.STOP_LOCAL"
        @Volatile var state = "STOPPED"
            private set
        @Volatile var connections = 0
            private set
    }

    private var server: WebSocketCommandServer? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = preferences(this)
        if (intent?.action == ACTION_STOP) {
            beginShutdown()
            return START_NOT_STICKY
        }
        if (state == "SHUTTING_DOWN") return START_NOT_STICKY
        if (observeForceStop(this)) { stopSelf(); return START_NOT_STICKY }
        val port = intent?.getIntExtra(EXTRA_PORT, 8765) ?: 8765
        val provided = intent?.getStringExtra(EXTRA_TOKEN)
        val policy = policy(this)
        if (provided == null && intent?.action != REFRESH && !policy.allowed) {
            if (server == null && !retryPending) stopSelf()
            return START_NOT_STICKY
        }
        val token = provided ?: prefs.getString("token", null)
        if (port != 8765 || token == null || !token.matches(Regex("[0-9a-f]{64}"))) {
            state = "ERROR"
            stopSelf()
            return START_NOT_STICKY
        }
        if (provided != null) prefs.edit().remove(STOPPED).apply()
        val restartMode = if (policy.enabled) START_STICKY else START_NOT_STICKY
        if (server != null || retryPending) return restartMode
        if (intent?.action == REFRESH && !policy.allowed) {
            stopSelf()
            return START_NOT_STICKY
        }
        startSource = if (provided != null) "manual" else intent?.getStringExtra(SOURCE) ?: "sticky"
        state = "STARTING"
        startForeground(NOTIFICATION_ID, notification())
        NativeNetworkClock.start(this)
        WirelessAdb.startRecovery(this)
        EmbeddedRdc.attach(this)
        openServer(port,token)
        main.post(refreshNotification)
        return restartMode
    }

    private fun notification(): Notification {
        val stopIntent = PendingIntent.getService(this, 1,
            Intent(this, ConnectionForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val (title, detail) = summary(this)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name) + " · " + title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect & Exit", stopIntent)
        if (!RuntimeHealth.accessibilityEnabled(this) && state!="SHUTTING_DOWN") {
            val settings=PendingIntent.getActivity(this,2,
                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_menu_preferences,"Enable Accessibility",settings)
        }
        return builder.build()

    }

    private var lastNotification: Pair<String,String>? = null
    private var observingGuest = false
    private var lastGuestProbe = 0L
    private val refreshNotification = object : Runnable {
        override fun run() {
            if (state == "STOPPED") return
            if (state != "SHUTTING_DOWN" && startSource !in setOf("activity_open","manual") && observeForceStop(this@ConnectionForegroundService)) {
                stopSelf()
                return
            }
            val snapshot = summary(this@ConnectionForegroundService)
            if (snapshot != lastNotification) {
                lastNotification = snapshot
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,notification())
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (state != "SHUTTING_DOWN" && !observingGuest && now-lastGuestProbe >= 10000 &&
                EmbeddedRdc.status(this@ConnectionForegroundService)["debian_configured"].asBoolean) {
                lastGuestProbe = now
                observingGuest = true
                Thread({
                    try { VmStartup.observe(this@ConnectionForegroundService) }
                    finally { main.post { observingGuest = false } }
                },"poco-guest-status").start()
            }
            main.postDelayed(this,2000)
        }
    }

    private fun beginShutdown() {
        if (state == "SHUTTING_DOWN") return
        preferences(this).edit().putBoolean(STOPPED,true).commit()
        state = "SHUTTING_DOWN"
        ++generation
        main.removeCallbacksAndMessages(null)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,notification())
        main.post(refreshNotification)
        val previous = server
        server = null
        connections = 0
        Thread({
            val errors = mutableListOf<String>()
            fun step(name:String, f:()->Unit) {
                try { f() } catch(e:Exception) { errors.add("$name:"+e.javaClass.simpleName) }
            }
            // Close admission and interrupt queued commands before draining jobs once.
            step("listener") { previous?.shutdown() }
            step("native_jobs") { NativeJobEngine.get(this).cancelAll() }
            step("adb_recovery") { WirelessAdb.stopRecovery() }
            step("network") { NativeNetworkClock.stop(this) }
            step("rdc_debian") {
                val result = EmbeddedRdc.shutdown(this)
                if (result !in setOf("poweroff_ssh_closed","not_configured")) errors.add("debian:$result")
                preferences(this).edit().putString("last_debian_shutdown",result).commit()
            }
            step("shell") { EmbeddedShell.stop() }
            step("adb") { WirelessAdb.disconnect(this,true) }
            preferences(this).edit().putString("last_shutdown_errors",errors.joinToString(";")).commit()
            main.post {
                state = "STOPPED"
                main.removeCallbacksAndMessages(null)
                sendBroadcast(Intent(ACTION_EXITED).setPackage(packageName))
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        },"poco-shutdown").start()
    }

    private var retryPending = false
    private var generation = 0
    private var delayMs = 1000L

    private fun openServer(port:Int, token:String) {
        val id = ++generation
        retryPending = false
        fun recover() {
            if (id != generation || retryPending) return
            retryPending = true
            state = "STARTING"
            val previous = server
            server = null
            connections = 0
            previous?.let { Thread({ it.shutdown() }, "ws-recovery-close").start() }
            main.postDelayed({ if (id == generation && policy(this).allowed) openServer(port,token) },delayMs)
            delayMs = minOf(30000L,delayMs*2)
        }
        try {
            server = WebSocketCommandServer(
                port = port, authToken = token, context = this,
                onLog = { android.util.Log.d("POCOServer",it) },
                onConnectionChange = { count -> main.post { if (id == generation && !retryPending) connections = count } },
                onStarted = { main.post { if(id == generation && !retryPending) { state = "RUNNING"; delayMs = 1000L } } },
                onFatal = { main.post { recover() } }
            )
            server?.start()
        } catch (e: Exception) {
            android.util.Log.e("POCOServer","Listener startup failed",e)
            recover()
        }
    }

    override fun onDestroy() {
        ++generation
        main.removeCallbacksAndMessages(null)
        EmbeddedRdc.detach(this)
        WirelessAdb.stopRecovery()
        NativeNetworkClock.stop(this)
        server?.let { Thread({ it.shutdown() }, "ws-service-close").start() }
        server = null
        connections = 0
        if (state != "ERROR") state = "STOPPED"
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }
}
