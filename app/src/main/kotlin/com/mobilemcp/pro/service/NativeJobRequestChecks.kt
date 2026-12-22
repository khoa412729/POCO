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

/** Existing request schema and authorization validation. */
internal fun jobStr(o: JsonObject, k: String): String? =
    o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
internal fun jobBool(o: JsonObject, k: String): Boolean? =
    o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
internal fun jobNumber(o: JsonObject, k: String, default: Long): Long {
    val e=o.get(k) ?: return default
    require(e.isJsonPrimitive && e.asJsonPrimitive.isNumber)
    return e.asString.toLong().also { require(it > 0 && it < Long.MAX_VALUE / 2) }
}
internal fun jobChild(o: JsonObject, k: String): JsonObject =
    o.get(k)?.takeIf { it.isJsonObject }?.asJsonObject ?: throw IllegalArgumentException(k)
internal fun jobId(p: JsonObject): String =
    jobStr(p, "job_id")?.takeIf { it.matches(jobIdPattern) }
        ?: throw IllegalArgumentException("job_id")
internal fun jobPackageName(o: JsonObject): String =
    jobStr(o,"package")?.takeIf { it.matches(Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")) }
        ?: throw IllegalArgumentException("package")
internal fun jobDisplay(o: JsonObject): Int {
    if (!o.has("display_id")) return 0
    val v=o.get("display_id")
    require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber)
    return v.asString.toInt().also { require(it>=0) }
}
internal fun jobSelector(o: JsonObject) {
    jobPackageName(o); jobDisplay(o)
    val vid=jobStr(o,"view_id"); val label=jobStr(o,"label")
    require(!vid.isNullOrBlank() || !label.isNullOrBlank())
    if(o.has("text_equals")) require(jobStr(o,"text_equals")!=null)
}
internal val jobActions = setOf("open","click","set_text","assert")
internal fun jobValidate(p: JsonObject): List<JsonObject> {
    jobId(p); jobNumber(p,"budget_ms",JOB_BUDGET_MS)
    val arr=p.getAsJsonArray("steps") ?: throw IllegalArgumentException("steps")
    require(arr.size()>0)
    val steps=arr.map { it.asJsonObject }
    for(s in steps) {
        val kind=jobStr(s,"action")
        require(kind in jobActions)
        jobNumber(s,"timeout_ms",STEP_TIMEOUT_MS)
        val post=jobChild(s,"post"); jobSelector(post)
        when(kind) {
            "open" -> { jobPackageName(s); jobDisplay(s) }
            "click","set_text" -> {
                val target=jobChild(s,"target");jobSelector(target)
                if(kind=="click") {
                    val effect=jobStr(s,"effect")
                    require(effect in setOf("navigate","edit","copy","send","delete","purchase"))
                } else {
                    require(jobStr(s,"expected_before")!=null && jobStr(s,"text")!=null)
                    require(jobPackageName(target)==jobPackageName(post))
                    // Omitted means the managed display. It never denotes display zero.
                    require(target.has("display_id")==post.has("display_id") && jobDisplay(target)==jobDisplay(post))
                    require(jobStr(target,"view_id")==jobStr(post,"view_id") && jobStr(target,"label")==jobStr(post,"label"))
                    require(jobStr(post,"text_equals")==jobStr(s,"text"))
                }
            }
        }
    }
    return steps
}
