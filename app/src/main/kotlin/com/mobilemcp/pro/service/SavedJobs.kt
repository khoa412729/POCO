package com.mobilemcp.pro.service

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Jobs the owner can run again without the AI. What a job types stays in memory, for the last few
 * jobs only; it is written down when the owner saves that job, and never otherwise.
 */
internal class SavedJobs(private val folder: File) {
    private val held = LinkedHashMap<String, JsonObject>()
    fun hold(plan: JsonObject) = synchronized(held) { jobStr(plan, "job_id")?.let { held.remove(it); held[it] = plan.deepCopy(); while (held.size > HELD) held.remove(held.keys.first()) }; Unit }
    fun holds(id: String) = synchronized(held) { id in held }
    private fun file(id: String) = File(folder, "$id.json").also { needArgument(id.matches(jobIdPattern), "job_id") }

    fun save(id: String, name: String, now: Long = System.currentTimeMillis()): SavedJob? {
        val plan = synchronized(held) { held[id] } ?: return null
        val r = JsonObject().apply { addProperty("name", name.trim()); addProperty("saved_ms", now); add("plan", plan.deepCopy().apply { for (k in listOf("job_id", "title", "sender")) remove(k) }) }
        write(id, r); return SavedJob(id, r)
    }
    fun all(): List<SavedJob> = folder.listFiles().orEmpty().filter { it.extension == "json" && it.nameWithoutExtension.matches(jobIdPattern) }
        .mapNotNull { f -> read(f.nameWithoutExtension)?.let { SavedJob(f.nameWithoutExtension, it) } }.sortedByDescending { it.at }
    fun has(id: String) = file(id).isFile
    fun rename(id: String, name: String) { read(id)?.let { it.addProperty("name", name.trim()); write(id, it) } }
    fun remove(id: String): Boolean = file(id).delete()
    private fun read(id: String): JsonObject? = runCatching { JsonParser.parseString(file(id).readText()).asJsonObject.takeIf { it.has("plan") } }.getOrNull()
    /** Written beside and then moved into place, so a stop halfway leaves the old one whole. */
    private fun write(id: String, r: JsonObject) {
        folder.mkdirs(); val next = File(folder, "$id.next")
        try { next.writeText(r.toString()); check(next.renameTo(file(id))) } finally { next.delete() }
    }
    private companion object { const val HELD = 20 }
}

internal class SavedJob(val id: String, private val r: JsonObject) {
    val name: String = jobStr(r, "name").orEmpty(); val at: Long = r["saved_ms"].asLong
    private val plan: JsonObject = r.getAsJsonObject("plan"); private val list = plan.getAsJsonArray("steps").map { it.asJsonObject }
    private fun part(s: JsonObject, k: String) = s[k]?.takeIf { it.isJsonObject }?.asJsonObject
    val total = list.size
    val app: String? = list.firstNotNullOfOrNull { s -> listOfNotNull(s, part(s, "target"), part(s, "post")).firstNotNullOfOrNull { jobStr(it, "package") } }

    /** The app to have open before the first step, and the screen where the job names the owner's own. Null when the job opens it itself. */
    val opens: Pair<String, Int?>? = list.first().takeIf { jobStr(it, "action") != "open" }?.let { s ->
        val at = part(s, "target") ?: part(s, "post"); app?.let { it to at?.get("display_id")?.asInt?.takeIf { d -> d == 0 } }
    }
    /** The same steps as a new job. A hidden screen it ran on may be gone, so it runs on the one there is now. */
    fun again(id: String, sender: String): JsonObject = plan.deepCopy().apply {
        addProperty("job_id", id); addProperty("title", name); addProperty("sender", sender)
        for (s in getAsJsonArray("steps").map { it.asJsonObject }) for (o in listOfNotNull(s, part(s, "target"), part(s, "post"))) if (o["display_id"]?.asInt != 0) o.remove("display_id")
    }
    /** Every step in the owner's words, with what it touches and what it types: this is the owner's own list. */
    fun steps(app: (String) -> String): List<String> = list.map { s ->
        val kind = jobStr(s, "action"); val what = when (kind) { "open" -> null; "set_text" -> jobStr(s, "text"); else -> jobStr(part(s, "target") ?: part(s, "post") ?: JsonObject(), "label") }
        if (kind == "open") "Mở " + app(jobStr(s, "package").orEmpty()) else (if (kind == "set_text") "Gõ" else WorkWords.step(kind) ?: "Bước") + (what?.takeIf { it.isNotBlank() }?.let { " “$it”" } ?: "")
    }
}
