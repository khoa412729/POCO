package com.mobilemcp.pro.service

import android.content.Context
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps the owner's PeerBridge relay (`$HOME/peerbridge-relay/relay.cjs`)
 * listening on the LAN after the app resumes from boot or an update.
 *
 * The relay holds no secret: the pinned SSH host key is checked end to end by
 * the peer. POCO only runs the file that is already there, with the packaged
 * Node, when the owner enabled it (`computing` action `peer_relay`) and nothing
 * listens on the port. A relay started by hand is left alone. This never
 * starts the Debian VM.
 */
internal object PeerRelay {
    const val PORT = 48765
    private const val PREF = "peer_relay"
    private const val TICK_SECONDS = 15L
    private const val LOG_LIMIT = 1L shl 20
    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "poco-peer-relay").apply { isDaemon = true }
    }
    private var host: NodePayload? = null
    private var task: ScheduledFuture<*>? = null
    private var child: Process? = null
    private var startedAt = 0L
    private var notBefore = 0L
    @Volatile private var state = "stopped"
    @Volatile private var restarts = 0
    @Volatile private var lastExit: Int? = null
    @Volatile private var lastExitAt: Long? = null
    @Volatile private var lastStartAt: Long? = null

    private fun prefs(c: Context) = c.getSharedPreferences("embedded_runtime", Context.MODE_PRIVATE)
    private fun enabled(c: Context) = prefs(c).getBoolean(PREF, false)
    private fun script(home: File) = File(home, "peerbridge-relay/relay.cjs")

    fun status(c: Context) = NativeCapabilities.objectOf(
        "enabled" to enabled(c), "state" to state, "port" to PORT,
        "restarts" to restarts, "last_exit" to lastExit, "last_exit_at_ms" to lastExitAt,
        "last_start_at_ms" to lastStartAt)

    @Synchronized fun attach(c: Context, payload: NodePayload) {
        host = payload
        val app = c.applicationContext
        if (task == null) task = worker.scheduleWithFixedDelay({ tick(app) }, 0L, TICK_SECONDS, TimeUnit.SECONDS)
    }

    @Synchronized fun detach() {
        task?.cancel(false)
        task = null
        host = null
        stopChild()
        state = "stopped"
    }

    @Synchronized fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(PREF, on).apply()
        notBefore = 0L
        restarts = 0
        if (task != null) worker.execute { tick(c.applicationContext) }
    }

    private fun stopChild() {
        val old = child ?: return
        child = null
        old.destroy()
        Thread({ if (!old.waitFor(5, TimeUnit.SECONDS)) old.destroyForcibly() }, "poco-peer-relay-stop").start()
    }

    /** Bind, not connect: a probe connection would open a relay session to the guest. */
    private fun portFree(): Boolean = runCatching {
        ServerSocket().use { it.reuseAddress = true; it.bind(InetSocketAddress(PORT)) }
        true
    }.getOrDefault(false)

    @Synchronized private fun tick(c: Context) {
        val payload = host ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val own = child
        if (own != null && !own.isAlive) {
            child = null
            lastExit = runCatching { own.exitValue() }.getOrNull()
            lastExitAt = System.currentTimeMillis()
            if (now - startedAt > 60_000L) restarts = 0
            notBefore = now + peerRelayBackoffMs(restarts++)
        }
        val file = script(payload.home)
        val step = peerRelayStep(enabled(c), file.isFile, child != null,
            portFree = child == null && enabled(c) && file.isFile && portFree(), now = now, notBefore = notBefore)
        state = step
        when (step) {
            "disabled" -> stopChild()
            "start" -> runCatching {
                val dir = file.parentFile!!
                val log = File(dir, "relay.log")
                if (log.length() > LOG_LIMIT) log.renameTo(File(dir, "relay.log.1"))
                child = payload.process(file.path).directory(dir).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log)).start()
                startedAt = now
                lastStartAt = System.currentTimeMillis()
                state = "running"
            }.onFailure {
                state = "start_failed"
                notBefore = now + peerRelayBackoffMs(restarts++)
            }
        }
    }
}

/** One supervision step. `external` means another process (a relay started by hand) holds the port. */
internal fun peerRelayStep(enabled: Boolean, scriptPresent: Boolean, ownAlive: Boolean,
                           portFree: Boolean, now: Long, notBefore: Long): String = when {
    !enabled -> "disabled"
    ownAlive -> "running"
    !scriptPresent -> "missing"
    !portFree -> "external"
    now < notBefore -> "backoff"
    else -> "start"
}

/** 1, 2, 4 … 60 s between restarts of a relay that keeps exiting. */
internal fun peerRelayBackoffMs(restarts: Int): Long = minOf(60L, 1L shl minOf(restarts, 6)) * 1000L
