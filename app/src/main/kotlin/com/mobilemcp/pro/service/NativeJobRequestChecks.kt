package com.mobilemcp.pro.service

import com.google.gson.*
import java.security.MessageDigest

// Reordered object fields are the same request. Array order still defines
// execution order. Journals created before this change keep their wire digest.
internal fun jobDigest(plan:JsonObject, legacy:Boolean=false):String {
    fun ordered(value:JsonElement):JsonElement = when {
        value.isJsonObject -> JsonObject().also { result ->
            val obj=value.asJsonObject
            for (key in obj.keySet().sorted()) result.add(key,ordered(obj.get(key)))
        }
        value.isJsonArray -> JsonArray().also { result ->
            for (element in value.asJsonArray) result.add(ordered(element))
        }
        else -> value
    }
    val json=Gson().toJson(if (legacy) plan else ordered(plan))
    return MessageDigest.getInstance("SHA-256").digest(json.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

internal const val JOB_BUDGET_MS=60000L
internal const val STEP_TIMEOUT_MS=5000L
internal val jobIdPattern=Regex("[a-f0-9]{32}")

/** Takes jobs out of the record, one or all, but for those in [keep]. An AtomicFile may have left a second file beside each. */
internal fun forgetJobs(folder: java.io.File, keep: Set<String>, only: String? = null): Int = folder.listFiles().orEmpty()
    .groupBy { it.name.substringBefore('.') }.filterKeys { it.matches(jobIdPattern) && it !in keep && (only == null || it == only) }
    .count { (_, files) -> files.map { it.delete() }.any { it } }

/** Existing request schema. */
internal fun jobStr(o: JsonObject, k: String): String? =
    o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
internal fun jobBool(o: JsonObject, k: String): Boolean? =
    o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
internal fun jobNumber(o: JsonObject, k: String, default: Long): Long {
    if (!o.has(k)) return default
    return capLong(o,k).also { needArgument(it > 0 && it < Long.MAX_VALUE / 2,k) }
}
internal fun jobChild(o: JsonObject, k: String): JsonObject =
    o.get(k)?.takeIf { it.isJsonObject }?.asJsonObject ?: throw InvalidArgument(k)
internal fun jobId(p: JsonObject): String =
    jobStr(p, "job_id")?.takeIf { it.matches(jobIdPattern) } ?: throw InvalidArgument("job_id")
internal fun jobPackageName(o: JsonObject): String =
    jobStr(o,"package")?.takeIf { it.matches(Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")) } ?: throw InvalidArgument("package")
internal fun jobDisplay(o: JsonObject): Int {
    if (!o.has("display_id")) return 0
    return capLong(o,"display_id").also { needArgument(it in 0..Int.MAX_VALUE,"display_id") }.toInt()
}
internal fun jobSelector(o: JsonObject) {
    jobPackageName(o); jobDisplay(o)
    val vid=jobStr(o,"view_id"); val label=jobStr(o,"label")
    needArgument(!vid.isNullOrBlank() || !label.isNullOrBlank(),"view_id")
    if(o.has("text_equals")) needArgument(jobStr(o,"text_equals")!=null,"text_equals")
}
/** Names a wrong field by its place in the plan, such as `steps[1].post.package`. */
private fun <T> inside(path: String, check: () -> T): T = try { check() }
    catch(e: InvalidArgument) { throw InvalidArgument(path+"."+e.argument) }

internal val jobActions = setOf("open","click","long_click","set_text","scroll_forward","scroll_backward","back","assert")
internal fun jobValidate(p: JsonObject): List<JsonObject> {
    jobId(p); jobNumber(p,"budget_ms",JOB_BUDGET_MS)
    val steps=p.get("steps")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }.orEmpty()
    needArgument(steps.isNotEmpty() && null !in steps,"steps")
    return steps.filterNotNull().onEachIndexed { i,step -> inside("steps[$i]") { jobStep(step) } }
}
private fun jobStep(s: JsonObject) {
    val kind=jobStr(s,"action")
    needArgument(kind in jobActions,"action")
    jobNumber(s,"timeout_ms",STEP_TIMEOUT_MS)
    val scroll=kind.orEmpty().startsWith("scroll_")
    // Without a target a scroll moves the largest list on the screen.
    val target=if(kind in setOf("click","long_click","set_text") || scroll && s.has("target")) jobChild(s,"target") else null
    val post=jobChild(s,"post"); inside("post") { jobSelector(post) }
    if(kind=="open") { jobPackageName(s); jobDisplay(s) }
    if(target==null) return
    inside("target") { jobSelector(target) }
    if(scroll) needArgument(jobPackageName(target)==jobPackageName(post),"post.package")
    if(kind=="set_text") {
        needArgument(jobStr(s,"text")!=null,"text")
        // The result is checked on the editor that was written.
        needArgument(jobPackageName(target)==jobPackageName(post),"post.package")
        // Omitted means the managed display. It never denotes display zero.
        needArgument(target.has("display_id")==post.has("display_id") && jobDisplay(target)==jobDisplay(post),"post.display_id")
        needArgument(jobStr(target,"view_id")==jobStr(post,"view_id"),"post.view_id")
        needArgument(jobStr(target,"label")==jobStr(post,"label"),"post.label")
        needArgument(jobStr(post,"text_equals")==jobStr(s,"text"),"post.text_equals")
    }
}
