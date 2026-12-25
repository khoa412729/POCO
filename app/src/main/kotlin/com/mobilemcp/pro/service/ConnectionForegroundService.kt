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
        @Volatile private var turns: WebSocketCommandServer? = null
        internal fun <T> inTurn(work: () -> T): T = turns?.inTurn(work) ?: work()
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
        private const val DEBIAN_STOP = "last_debian_shutdown"
        /** How the last disconnect ended Debian, see [VmStartup.shutdown]. */
        internal fun debianStop(c: Context) = preferences(c).getString(DEBIAN_STOP,null).orEmpty()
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
        set(value) { field = value; turns = value }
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
        prefs.edit().remove(DEBIAN_STOP).apply()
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

        val told = told; val words = told.title to told.text; val doing = told.doing
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(words.first)
            .setContentText(words.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words.second))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, told.cut, stopIntent)
        // Something is running: how long it has been, and for a job how many of its steps are done.
        if (doing != null) builder.setSubText("Đang chạy").setUsesChronometer(true).setShowWhen(true).setWhen(doing.since)
        else builder.setShowWhen(false)
        doing?.job?.let { builder.setProgress(it.total, it.done, false) }
        if (!RuntimeHealth.accessibilityEnabled(this) && state!="SHUTTING_DOWN") {
            val settings=PendingIntent.getActivity(this,2,
                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_menu_preferences,"Bật Trợ năng",settings)
        }
        return builder.build()

    }

    /** What the notification says, read beside the main thread, and the work it is about. */
    private class Told(val title: String, val text: String, val cut: String, val doing: com.mobilemcp.pro.home.Doing? = null) {
        val key get() = "$title|$text|$cut|${doing?.since}|${doing?.job?.done}"
    }
    @Volatile private var told = Told("Đang nối", "Đang mở các đường vào máy.", "Ngắt kết nối")
    private fun tell() {
        val shot = com.mobilemcp.pro.home.Snapshot.read(this); val doing = shot.doing.firstOrNull(); val more = shot.doing.size - 1
        val words = shot.state.home(shot.doing)
        told = Told(words.title, (if (doing == null && !shot.state.stopped) "Không có gì đang chạy. " else "") + words.sub + (if (doing != null && more > 0) " Cùng lúc còn $more tiến trình nữa." else ""), shot.state.cut, doing)
    }
    private var reading = false
    private var lastNotification: String? = null
    private var observingGuest = false
    private var lastGuestProbe = 0L
    private val refreshNotification = object : Runnable {
        override fun run() {
            if (state == "STOPPED") return
            if (state != "SHUTTING_DOWN" && startSource !in setOf("activity_open","manual") && observeForceStop(this@ConnectionForegroundService)) {
                stopSelf()
                return
            }
            if (!reading) {
                reading = true
                Thread({
                    try { tell() } catch (e: Exception) { android.util.Log.w("POCOServer", "Notification: " + e.javaClass.simpleName) }
                    main.post {
                        reading = false
                        val key = told.key
                        if (key != lastNotification && state != "STOPPED") {
                            lastNotification = key
                            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,notification())
                        }
                    }
                },"poco-notification").start()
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
        told = Told("Đang ngắt", com.mobilemcp.pro.home.HomeState.closing(EmbeddedRdc.status(this)["debian_configured"].asBoolean), told.cut)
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
                preferences(this).edit().putString(DEBIAN_STOP,result).commit()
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
        // Android keeps the entry of a removed feature in the app's notification settings until the app deletes it.
        for (id in listOf("production_vision", "projection_lab")) notificationManager.deleteNotificationChannel(id)
    }
}
