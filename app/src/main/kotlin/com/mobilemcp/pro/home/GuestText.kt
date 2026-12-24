package com.mobilemcp.pro.home

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mobilemcp.pro.R
import com.mobilemcp.pro.service.WorkWords
import com.mobilemcp.pro.service.programsIn
import java.time.Instant

/** One command in Debian's own log of jobs, as the owner reads it. */
internal class GuestJob(r: JsonObject) {
    val id = r.word("id"); val state = r.word("state")
    /** As it was sent: the line that shows it the way back to Android is the app's own. */
    val command = r.word("command").replace(Regex("^export POCO_ANDROID_SOCKET=.*;\\n"), "")
    private val names = programsIn(command)
    val title = r.word("title").ifEmpty { WorkWords.programs(names) }
    val tools = WorkWords.tools(names)
    val running get() = state == "running"
    val created = time(r.word("created")); val ended = time(r.word("ended"))
    private val code = r["exit_code"]?.takeIf { it.isJsonPrimitive }?.asInt
    val fine get() = running || state == "done" && code == 0
    val result: String = (if (ended >= created && created > 0) " sau " + JobLine.span(ended - created) else "").let { after ->
        when (state) {
            "running" -> "Đang chạy"; "stopped" -> "Đã dừng$after"
            "done" -> if (code == 0) "Xong$after" else if (code == null) "Bị ngắt giữa chừng$after" else "Lỗi$after, mã $code"
            "failed" -> "Không chạy được" + r.word("error").let { if (it.isEmpty()) "" else ": $it" }
            "cut" -> if (r.word("reason") == "debian_stopped") "Đứt giữa chừng vì Debian tắt" else "Đứt giữa chừng, có thể do máy thiếu bộ nhớ"
            else -> "Chưa rõ kết quả"
        }
    }
    private fun time(t: String) = runCatching { Instant.parse(t).toEpochMilli() }.getOrDefault(0L)
}

/** An assistant whose own app reaches Debian without this one. */
internal enum class Helper(val label: String, val app: String, val icon: Int, val service: String) {
    CLAUDE("Claude", "Claude", R.drawable.home_claude, "poco-claude-remote.service"), CODEX("Codex", "ChatGPT", R.drawable.home_codex, "poco-codex-remote.service");
    /** The last line counts its processes: beside the wrapper there is a server only once it could start. */
    val look = "systemctl show $service -p LoadState -p ActiveState -p SubState -p ActiveEnterTimestamp --timestamp=unix; wc -l 2>/dev/null </sys/fs/cgroup/system.slice/$service/cgroup.procs || true"
    val restart = "sudo -n systemctl restart $service"
}
internal enum class HelperHere(val words: String) {
    ON("Đang chạy"), NO_NETWORK("Đang chờ có mạng"), STARTING("Đang khởi động"), OFF("Đang tắt"), ABSENT("Chưa cài trong Debian")
}
internal class HelperSeen(val state: HelperHere, val since: Long)

internal class GuestItem(val name: String, val dir: Boolean, val size: Long, val at: Long)
internal class GuestFolder(val path: String, val parent: String?, val items: List<GuestItem>) { fun at(name: String) = path.trimEnd('/') + "/" + name }

/** What the pages ask Debian, and how they read its answers. */
internal object Guest {
    const val JOBS = "poco-job list"
    /** Both are asked in one go. */
    val HELPERS = Helper.values().joinToString("; echo ---; ") { it.look }
    fun helpers(out: String): Map<Helper, HelperSeen> = Helper.values().zip(out.split("\n---\n").map(::helper)).toMap()
    /** Finished ones only; what runs, and what is to run again, stays in the log. */
    const val FORGET_JOBS = "poco-job clear"
    /** A code for the ChatGPT app, good for ten minutes. */
    const val PAIR_CODEX = "PATH=\"\$HOME/.local/bin:\$PATH\" timeout 60 codex remote-control pair --json 2>/dev/null"
    /** Where the phone's files arrive. */
    const val INBOX = "AI-Workspace/Inbox"

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    fun output(id: String) = "poco-job output ${quote(id)} 2>&1 | tail -c 20000"
    fun stop(id: String) = "poco-job stop ${quote(id)}"
    fun forget(id: String) = "poco-job remove ${quote(id)}"
    fun jobs(out: String): List<GuestJob> = out.lineSequence().mapNotNull { l -> runCatching { GuestJob(JsonParser.parseString(l).asJsonObject) }.getOrNull() }
        .filter { it.id.isNotEmpty() }.sortedWith(compareBy({ !it.running }, { -it.created })).toList()
    /** Work in Debian that its log tells of by name is shown once, by that name. What came from afar still says so. */
    fun once(doing: List<Doing>, running: List<GuestJob>): Pair<List<Doing>, List<Pair<GuestJob, Boolean>>> {
        fun same(d: Doing, j: GuestJob) = d.way == Way.DEBIAN && kotlin.math.abs(d.since - j.created) < 5000
        return doing.filter { d -> running.none { same(d, it) } } to running.map { j -> j to doing.any { it.afar && same(it, j) } }
    }
    fun helper(out: String): HelperSeen {
        val v = out.lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }; val processes = out.trim().lineSequence().last().trim().toIntOrNull()
        val state = when {
            v["LoadState"] == "not-found" -> HelperHere.ABSENT
            v["ActiveState"] == "active" -> if (processes == 1) HelperHere.NO_NETWORK else HelperHere.ON
            v["ActiveState"] in setOf("activating", "deactivating", "reloading") -> HelperHere.STARTING
            else -> HelperHere.OFF
        }
        return HelperSeen(state, (v["ActiveEnterTimestamp"]?.removePrefix("@")?.toLongOrNull() ?: 0L) * 1000)
    }

    /** The code to type, and until when it is good. */
    fun pairing(out: String): Pair<String, Long> { val r = JsonParser.parseString(out.trim().lines().last()).asJsonObject; return r["manualPairingCode"].asString to r["expiresAt"].asLong * 1000 }

    private const val LOOK = "import json,os,sys\np=os.path.realpath(next((d for d in map(os.path.expanduser,sys.argv[1:]) if os.path.isdir(d)),os.path.expanduser(sys.argv[1])))\nr=[]\nfor e in os.scandir(p):\n if e.name.startswith('.'): continue\n try: s=e.stat(); r.append({'name':e.name,'dir':e.is_dir(),'size':s.st_size,'at':int(s.st_mtime)})\n except OSError: pass\nprint(json.dumps({'path':p,'parent':None if p=='/' else os.path.dirname(p),'items':r}))"
    /** The first of these folders that is there. */
    fun look(vararg path: String) = "python3 -I -c ${quote(LOOK)} " + path.joinToString(" ") { quote(it) }
    fun folder(out: String): GuestFolder {
        val r = JsonParser.parseString(out).asJsonObject
        return GuestFolder(r.word("path"), r.word("parent").ifEmpty { null }, r.rows("items").map { GuestItem(it.word("name"), it.yes("dir"), it["size"]?.asLong ?: 0L, (it["at"]?.asLong ?: 0L) * 1000) }
            .sortedWith(compareBy<GuestItem> { !it.dir }.thenByDescending { if (it.dir) 0L else it.at }.thenBy { it.name.lowercase() }))
    }
    /** Makes the folder for the phone's files when it is not there yet, and lists it. */
    val inbox get() = "mkdir -p ${quote(INBOX)} && " + look(INBOX)
}

/** The same name, or the next free one like it. */
internal fun freeName(name: String, taken: Set<String>): String {
    if (name !in taken) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(2) { it + 1 }.map { name.substring(0, dot) + " ($it)" + name.substring(dot) }.first { it !in taken }
}

/** The owner's own way for another machine on the same Wi-Fi to get into Debian, as the app reports it. */
internal class PeerWords(seen: JsonObject?) {
    val on = seen?.yes("enabled") == true
    private val state = seen?.word("state").orEmpty(); private val port = seen?.word("port").orEmpty()
    val look = if (!on) Look.OFF else if (state == "running" || state == "external") Look.GOOD else Look.WAIT
    val words = if (!on) "Đang tắt. Bật lên thì máy khác cùng Wi-Fi vào được Debian" else when (state) {
        "running" -> "Máy khác cùng Wi-Fi vào được Debian qua cổng $port"
        "external" -> "Đang chạy bằng bản bạn tự bật, ở cổng $port"
        "missing" -> "Thiếu tệp peerbridge-relay/relay.cjs nên chưa chạy được"
        "backoff", "start_failed" -> "Vừa bị tắt giữa chừng, app đang tự bật lại"
        else -> "Đang bật"
    }
}
