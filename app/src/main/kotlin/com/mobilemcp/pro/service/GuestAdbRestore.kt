package com.mobilemcp.pro.service

import android.content.Context
import android.os.SystemClock
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Lets the enrolled Debian guest ask POCO to re-enable Wireless debugging while
 * the guest has no ADB route. Only after the owner delegates it; otherwise an
 * owner's "off" stays off. Read on the existing guest observation tick over the
 * enrolled guest shell; no listener or scheduler.
 *
 * The guest writes "<id> <created> <mac>" with mac = HMAC-SHA256 over
 * "poco-adb-restore|<id>|<created>" keyed by the API token, the same authority
 * as the explicit connectivity restore. Each request is claimed by rename
 * (single use), checked for replay and age on the guest clock, and answered
 * with a durable acknowledgement file.
 */
internal object GuestAdbRestore {
    const val MAX_AGE_S = 120L
    private const val SKEW_S = 5L
    private const val SEEN_KEEP = 64
    private const val IDLE_POLL_MS = 30000L
    private val line = Regex("""([0-9a-f]{32}) ([0-9]{1,12}) ([0-9]{1,12}) ([0-9a-f]{64})""")

    data class Request(val id: String, val created: Long, val now: Long, val mac: String)

    fun parse(stdout: String?): Request? =
        stdout?.trim()?.let { line.matchEntire(it) }?.destructured?.let { (id, created, now, mac) ->
            Request(id, created.toLong(), now.toLong(), mac)
        }

    fun mac(token: String, id: String, created: Long): String =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            doFinal("poco-adb-restore|$id|$created".toByteArray(Charsets.UTF_8))
        }.joinToString("") { "%02x".format(it.toInt() and 255) }

    fun verdict(request: Request?, token: String?, seen: Collection<String>): String = when {
        request == null -> "malformed"
        token == null || !token.matches(Regex("[0-9a-f]{64}")) -> "unauthenticated"
        !MessageDigest.isEqual(mac(token, request.id, request.created).toByteArray(), request.mac.toByteArray()) ->
            "unauthenticated"
        request.id in seen -> "replayed"
        request.now - request.created !in -SKEW_S..MAX_AGE_S -> "expired"
        else -> "accepted"
    }

    // Accepted IDs stay while their request could still pass the age check, plus a recent cushion
    // in case the guest clock is set back.
    fun retainSeen(seen: List<Pair<String, Long>>, now: Long): List<Pair<String, Long>> =
        seen.filterIndexed { i, (_, created) -> now - created <= MAX_AGE_S || i >= seen.size - SEEN_KEEP }

    fun decodeSeen(raw: String?): List<Pair<String, Long>> = raw.orEmpty().split(',').mapNotNull {
        Regex("([0-9a-f]{32}):([0-9]{1,12})").matchEntire(it)?.destructured?.let { (id, t) -> id to t.toLong() }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("wireless_adb_connection", Context.MODE_PRIVATE)

    private val config = """
        root="${'$'}{XDG_CONFIG_HOME:-${'$'}HOME/.config}"
        cfg="${'$'}root/poco-release"
        if [ ! -d "${'$'}cfg" ]; then cfg="${'$'}root/nova-release"; fi
    """.trimIndent()

    // Claim by rename so that a request is consumed once, whatever its verdict.
    internal val claim = "set -eu\n" + config + "\n" + """
        f="${'$'}cfg/adb-restore.request"
        if [ ! -f "${'$'}f" ] || [ -L "${'$'}f" ]; then exit 3; fi
        claim="${'$'}cfg/adb-restore.claim.${'$'}${'$'}"
        mv -T -- "${'$'}f" "${'$'}claim"
        if [ -L "${'$'}claim" ] || [ ! -f "${'$'}claim" ]; then rm -f -- "${'$'}claim"; exit 4; fi
        line="${'$'}(head -c 256 -- "${'$'}claim" | head -n 1)"
        rm -f -- "${'$'}claim"
        id=; created=; mac=
        read -r id created mac <<EOF || true
        ${'$'}line
        EOF
        printf '%s %s %s %s\n' "${'$'}id" "${'$'}created" "${'$'}(date +%s)" "${'$'}mac"
    """.trimIndent()

    // Only validated hex and fixed verdict words are interpolated.
    internal fun ack(id: String, result: String): String {
        require(id.matches(Regex("[0-9a-f]{32}|-")) && result.matches(Regex("[a-z_]{1,32}")))
        return "set -eu\n" + config + "\n" + """
            umask 077
            tmp="${'$'}(mktemp "${'$'}cfg/adb-restore.ack.XXXXXX")"
            printf 'id=%s\nresult=%s\nnow=%s\n' '$id' '$result' "${'$'}(date +%s)" > "${'$'}tmp"
            mv -T -- "${'$'}tmp" "${'$'}cfg/adb-restore.ack"
        """.trimIndent()
    }

    private fun exec(c: Context, command: String) = runCatching {
        RequestDeadline.run(System.currentTimeMillis() + 12000) {
            EmbeddedRdc.handle(c, NativeCapabilities.objectOf("action" to "exec", "command" to command, "direct" to true))
        }
    }.getOrNull()

    @Volatile private var lastEmptyPoll = 0L

    private fun deliver(c: Context, id: String, result: String): Boolean =
        exec(c, ack(id, result))?.get("exit_code")?.asInt == 0

    fun observe(c: Context) {
        val p = prefs(c)
        // An acknowledgement survives a failed delivery; the restore itself is never repeated.
        p.getString("guest_restore_pending_ack", null)?.split(' ')?.takeIf { it.size == 2 }?.let { (id, result) ->
            if (runCatching { deliver(c, id, result) }.getOrDefault(false))
                p.edit().remove("guest_restore_pending_ack").apply()
        }
        if (!Connectivity.guestRestoreDelegated(c) || !Connectivity.guestRestoreApplies(c)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastEmptyPoll < IDLE_POLL_MS) return
        val claimed = exec(c, claim) ?: return
        when (claimed.get("exit_code")?.asInt) {
            0 -> lastEmptyPoll = 0L
            3 -> { lastEmptyPoll = now; return }
            else -> return
        }
        val request = parse(claimed.get("stdout")?.takeUnless { it.isJsonNull }?.asString)
        val token = c.getSharedPreferences("local_pilot", Context.MODE_PRIVATE).getString("token", null)
        val seen = decodeSeen(p.getString("guest_restore_seen", null))
        var result = verdict(request, token, seen.map { it.first })
        if (result == "accepted") {
            val kept = retainSeen(seen + (request!!.id to request.created), request.now)
            // Fail closed: never act on a request whose use could not be recorded.
            result = if (!p.edit().putString("guest_restore_seen",
                    kept.joinToString(",") { "${it.first}:${it.second}" }).commit()) "persist_failed"
            else synchronized(Connectivity) {
                // Delegation can be revoked while the guest shell runs; decide again under its lock.
                if (!Connectivity.guestRestoreDelegated(c) || !Connectivity.guestRestoreApplies(c)) "not_delegated"
                else Connectivity.handle(c, NativeCapabilities.objectOf("action" to "restore"))
                    .get("last_restore")?.asString?.takeIf { it.matches(Regex("[a-z_]{1,32}")) } ?: "requested"
            }
        }
        val id = request?.id ?: "-"
        p.edit().putString("guest_restore_last", "$id $result").putString("guest_restore_pending_ack", "$id $result")
            .commit()
        if (deliver(c, id, result)) p.edit().remove("guest_restore_pending_ack").apply()
    }
}
