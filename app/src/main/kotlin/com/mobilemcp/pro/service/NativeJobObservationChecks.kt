package com.mobilemcp.pro.service

import com.google.gson.*
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode

/** Existing observation and selector matching. */
internal fun jobActualText(n: JsonObject): String? =
    if(jobBool(n,"showing_hint")==true) "" else jobStr(n,"text")
internal fun jobMatching(frame: JsonObject, sel: JsonObject, actionable: String?): List<JsonObject> {
    if(jobStr(frame,"package")!=jobPackageName(sel)) return emptyList()
    val geo=frame.getAsJsonObject("geometry") ?: return emptyList()
    val display=geo.get("display_id")?.asInt ?: return emptyList()
    if((if(sel.has("display_id")) display!=jobDisplay(sel) else display<=0) ||
        jobBool(geo,"window_bounds_verified")!=true) return emptyList()
    val vid=jobStr(sel,"view_id"); val label=jobStr(sel,"label"); val text=jobStr(sel,"text_equals")
    val nodes=frame.getAsJsonArray("nodes").map { it.asJsonObject }
    fun says(n: JsonObject, field: String) = label==jobStr(n,field) && jobBool(n,field+"_complete")!=false
    fun named(by: (JsonObject) -> Boolean) = nodes.filter { n ->
        (vid==null || jobStr(n,"view_id")==vid) && (label==null || by(n)) &&
        (text==null || (jobActualText(n)==text && jobBool(n,"text_complete")!=false &&
            (jobBool(n,"editable")==true || jobBool(n,"text_complete")==true)))
    }
    // An editor shows its hint as text only while empty. The hint still names it afterwards.
    val found=named { says(it,"text") || says(it,"description") }
        .ifEmpty { named { jobBool(it,"editable")==true && says(it,"hint") } }
    if(actionable==null) return found
    val able=jobAble[actionable]
    fun takes(n: JsonObject) = jobBool(n,"enabled")==true && (able==null || jobBool(n,able)==true)
    return found.filter(::takes).ifEmpty {
        if(actionable=="set_text") emptyList() else listOfNotNull(found.singleOrNull()?.let { around(nodes.filter(::takes),it) })
    }
}
private val jobAble = mapOf("click" to "clickable","long_click" to "long_clickable","set_text" to "editable",
    "scroll_forward" to "scrollable","scroll_backward" to "scrollable")
private fun box(n: JsonObject): List<Int>? = n.getAsJsonArray("bounds")?.map { it.asInt }?.takeIf { it.size==4 }
private fun List<Int>.holds(o: List<Int>) = this[0]<=o[0] && this[1]<=o[1] && this[2]>=o[2] && this[3]>=o[3]
/** The one innermost box around [n]: a row takes the press, its label does not. */
private fun around(boxes: List<JsonObject>, n: JsonObject): JsonObject? {
    val own=box(n) ?: return null
    val holding=boxes.mapNotNull { b -> box(b)?.takeIf { it.holds(own) }?.let { b to it } }
    return holding.filter { (_,inner) -> holding.all { it.second.holds(inner) } }.singleOrNull()?.first
}
/** The largest list on the screen [sel] describes. */
internal fun jobList(frame: JsonObject, sel: JsonObject): JsonObject? =
    jobMatching(frame,JsonObject().apply { for(k in listOf("package","display_id")) sel.get(k)?.let { add(k,it) } },"scroll_forward")
        .maxByOrNull { n -> box(n)?.let { (it[2]-it[0]).toLong()*(it[3]-it[1]) } ?: 0L }

/** Which step of a chain stopped, and why, in one sentence. */
internal fun jobStopWords(r: JsonObject): String {
    val reason=jobStr(r,"reason") ?: jobStr(r,"state") ?: "UNKNOWN_JOB_STATE"
    val step=r.get("active_step")?.asInt ?: return reason
    val kind=jobStr(r,"active_action").orEmpty()
    val at="Step ${step+1} of ${r.get("total")?.asInt} ($kind)"
    if(reason=="CANCELLED") return "$at was cancelled"
    if(reason!="DEADLINE") return "$at stopped: "+(jobStr(r,"detail") ?: reason)
    val n=r.get("matches")?.asInt
    val sent=jobStr(r,"phase")=="AWAITING_POST"
    val unread="the app's window could not be read"+jobStr(r,"unread")?.let { " ($it)" }.orEmpty()
    if(sent || kind=="assert" || kind.startsWith("scroll_")) return at+(if(sent) " was sent, but " else " stopped: ")+when {
        n==null -> unread
        n>1 -> "the expected result matched $n places, one is needed"
        else -> "the expected result was not on screen in time"
    }
    return "$at was not sent: "+when(n) {
        null -> unread
        0 -> "no match for its target on screen"
        1 -> "its target is on screen but does not take this action"
        else -> "$n matches for its target, one is needed"
    }
}

/** Re-observe only an explicit pre-dispatch rejection of a target that moved or changed. The selector is applied anew. */
internal const val STALE_RETRY_MARGIN_MS = 250L
private fun JsonObject.flag(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
/** True when the refusal came before Android was asked, so the step had no effect. */
internal fun jobNothingSent(result: CommandResponse): Boolean = !result.success &&
    (result.data?.flag("action_dispatched") == false || result.code in refusedFirst)
private val refusedFirst = listOf(FailureCode.APP_ON_MAIN_SCREEN, FailureCode.APP_NOT_LAUNCHABLE, FailureCode.DISPLAY_UNAVAILABLE,
    FailureCode.KEY_UNAVAILABLE, FailureCode.INVALID_ARGUMENT).map { it.name }
internal fun jobRetryStaleTarget(kind: String, result: CommandResponse, remainingMs: Long): Boolean {
    val data = result.data ?: return false
    return kind != "open" && !result.success && data.flag("action_dispatched") == false &&
        (data.flag("stale_target") == true || result.code == FailureCode.NODE_CHANGED.name) && remainingMs > STALE_RETRY_MARGIN_MS
}
