package com.mobilemcp.pro.service

import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.model.ExecutionStatus

// General UI primitives. No unattended loops, no lock-screen bypass.
// state excludes geometry, so movement alone is distinguishable from a changed node.
internal data class UiTarget(val path: List<Int>,val signature: String,val state: String)
// Caller-selected observation budgets. Defaults retain the existing latency
// profile. They are not application admission or authorization decisions.
internal data class ObservationBudget(val maxDepth:Int=96,val maxVisited:Int=6000,
    val maxTargets:Int=500,val maxMillis:Long=3000L,val editorUnits:Int=2000) {
    fun fields() = mapOf("max_depth" to maxDepth, "max_visited" to maxVisited, "max_targets" to maxTargets,
        "max_millis" to maxMillis, "editor_units" to editorUnits)
}

internal fun String.observationPrefix(units:Int):String {
    if(length<=units)return this
    val end=if(units>0 && this[units-1].isHighSurrogate() && this[units].isLowSurrogate()) units-1 else units
    return substring(0,end)
}
internal fun AccessibilityRuntime.observationBudget(p:JsonObject):ObservationBudget {
    val defaults=ObservationBudget()
    val raw=p.get("observation_budget") ?: return defaults
    require(raw.isJsonObject){"Invalid observation budget"}
    val b=raw.asJsonObject
    require(b.keySet().all{it in defaults.fields()}){"Unknown observation budget field"}
    fun number(k:String,default:Long):Long {
        val v=b.get(k) ?: return default
        require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber && v.asString.matches(Regex("[1-9][0-9]*"))){"Invalid observation budget"}
        return v.asString.toLong()
    }
    fun count(k:String,default:Int):Int {
        val v=number(k,default.toLong())
        require(v<=Int.MAX_VALUE){"Observation count exceeds integer range"}
        return v.toInt()
    }
    return ObservationBudget(count("max_depth",defaults.maxDepth),count("max_visited",defaults.maxVisited),
        count("max_targets",defaults.maxTargets),number("max_millis",defaults.maxMillis),
        count("editor_units",defaults.editorUnits))
}
internal data class UiFrame(val token: String,val pkg: String,val window: Int,val created: Long,
    val targets: Map<String,UiTarget>,val fingerprint: String,val geometry: String,val budget:ObservationBudget)
private fun Rect.coordinates() = listOf(left, top, right, bottom)

// Ownership of the selected root passes to the caller. The window list is
// short-lived, so keep only the identity and bounds of the very window used.
private data class SelectedRoot(
    val root: AccessibilityNodeInfo,
    val displayId: Int,
    val windowId: Int?,
    val bounds: List<Int>?
)

/** An app's selection handles and toolbars are windows of their own. The one that takes input is the app. */
internal fun <T> inputWindow(windows: List<T>, focused: (T) -> Boolean): T? = windows.singleOrNull() ?: windows.singleOrNull(focused)

private fun AccessibilityRuntime.virtualWindow(expected: String, displayId: Int): SelectedRoot? {
    if (displayId <= 0) return null
    val all = service.windowsOnAllDisplays
    val found = mutableListOf<Pair<SelectedRoot, Boolean>>()
    var selected: SelectedRoot? = null
    try {
        for (w in all.get(displayId).orEmpty()) {
            if (w.displayId != displayId || w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = w.root ?: continue
            try {
                val actual=root.packageName?.toString() ?: continue
                if ((expected.isNotBlank() && actual != expected) || !root.isVisibleToUser) continue
                val bounds = Rect().also { w.getBoundsInScreen(it) }
                found.add(SelectedRoot(root, w.displayId, w.id, bounds.coordinates()) to w.isFocused)
            } finally {
                if (found.lastOrNull()?.first?.root !== root) root.recycle()
            }
        }
        selected = inputWindow(found) { it.second }?.first
        return selected
    } finally {
        for ((window, _) in found) if (window !== selected) window.root.recycle()
        for (i in 0 until all.size()) all.valueAt(i).forEach { it.recycle() }
    }
}

internal fun AccessibilityRuntime.virtualEditorRoot(expected: String, displayId: Int) =
    virtualWindow(expected, displayId)?.root

private fun AccessibilityRuntime.physicalWindow(pkg: String): SelectedRoot? {
    val root = rootFor(pkg, 0) ?: return null
    try {
        val windows = service.windows
        try {
            val w = windows.firstOrNull { it.displayId == 0 && it.id == root.windowId }
            val bounds = w?.let { Rect().apply { it.getBoundsInScreen(this) }.coordinates() }
            return SelectedRoot(root, 0, w?.id, bounds)
        } finally {
            windows.forEach { it.recycle() }
        }
    } catch (error: Throwable) {
        root.recycle()
        throw error
    }
}

internal data class UiWindow(val root: AccessibilityNodeInfo, val geometry: WindowGeometry)

private fun AccessibilityRuntime.windowGeometry(selected: SelectedRoot): WindowGeometry {
    val rootBounds = Rect().also { selected.root.getBoundsInScreen(it) }
    val display = getSystemService(DisplayManager::class.java)?.getDisplay(selected.displayId)
    val size = Point()
    display?.getRealSize(size)
    return WindowGeometry(selected.displayId, selected.windowId, selected.root.windowId,
        selected.bounds, rootBounds.coordinates(), size.x, size.y,
        if (display?.isValid == true) display.rotation else -1)
}

internal fun AccessibilityRuntime.resolveUiWindow(pkg: String, display: Int): UiWindow? {
    if (!attached) return null
    val selected = (if (display == 0) physicalWindow(pkg) else virtualWindow(pkg, display)) ?: return null
    try {
        return UiWindow(selected.root, windowGeometry(selected))
    } catch (error: Throwable) {
        selected.root.recycle()
        throw error
    }
}

internal fun AccessibilityRuntime.currentGeometry(pkg: String, display: Int): WindowGeometry? {
    val current = resolveUiWindow(pkg, display) ?: return null
    return try { current.geometry } finally { current.root.recycle() }
}

internal fun AccessibilityRuntime.hashUi(s:String):String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
// POCO no longer withholds password, passcode or code fields. Whatever Android masks in the
// accessibility tree stays masked by Android; nothing more is filtered here.
@Suppress("UNUSED_PARAMETER")
internal fun AccessibilityRuntime.signature(n:AccessibilityNodeInfo):String {
    val b=android.graphics.Rect();n.getBoundsInScreen(b)
    return hashUi(listOf(n.className,n.viewIdResourceName,n.text,n.contentDescription,n.hintText,
        b.flattenToString(),n.isEnabled,n.isVisibleToUser,n.isChecked,n.isSelected,n.isFocused,
        n.textSelectionStart,n.textSelectionEnd,n.isShowingHintText).joinToString("|"))
}
internal fun AccessibilityRuntime.nodeState(n:AccessibilityNodeInfo):String =
    hashUi(listOf(n.className,n.viewIdResourceName,n.text,n.contentDescription,n.hintText,
        n.isEnabled,n.isVisibleToUser,n.isChecked,n.isSelected,n.isFocused,
        n.textSelectionStart,n.textSelectionEnd,n.isShowingHintText).joinToString("|"))
internal fun AccessibilityRuntime.snapshot(
    window: UiWindow, includeText: Boolean, budget: ObservationBudget,
    started: Long = SystemClock.elapsedRealtime()
): Pair<JsonObject, UiFrame> {
    val root = window.root
    val pkg=root.packageName.toString(); val nodes=com.google.gson.JsonArray()
    val targets=linkedMapOf<String,UiTarget>();val signatures=mutableListOf<String>()
    // Keep the complete bounded traversal: no invisible-parent pruning or hidden-node actions.
    // Larger budgets cover dense UI trees; stop immediately on exhaustion and fail closed.
    val maxDepth=budget.maxDepth;val maxVisited=budget.maxVisited;val maxTargets=budget.maxTargets;val maxMillis=budget.maxMillis
    var visited=0;var truncated=false;var deepest=0
    var truncationReason=""
    fun visit(n:AccessibilityNodeInfo,path:List<Int>,depth:Int):Boolean {
        if(truncated)return false
        val reason=when {
            depth>maxDepth->"depth"
            visited>=maxVisited->"visited"
            targets.size>=maxTargets->"targets"
            android.os.SystemClock.elapsedRealtime()-started>=maxMillis->"time"
            else->""
        }
        if(reason.isNotEmpty()){truncated=true;truncationReason=reason;return false}
        visited++;deepest=maxOf(deepest,depth)
        if(n.isVisibleToUser && n.packageName?.toString()==pkg) {
            val b=android.graphics.Rect();n.getBoundsInScreen(b)
            val text=n.text?.toString().orEmpty()
            val desc=n.contentDescription?.toString().orEmpty()
            val hint=n.hintText?.toString().orEmpty()
            if(text.isNotBlank() || desc.isNotBlank() || hint.isNotBlank() || n.isClickable || n.isEditable || n.isScrollable || n.isLongClickable) {
                val id="n"+targets.size
                val sig=signature(n);targets[id]=UiTarget(path,sig,nodeState(n));signatures.add(path.joinToString(".")+sig)
                nodes.add(JsonObject().apply {
                    addProperty("id",id);addProperty("class",n.className?.toString().orEmpty())
                    if(includeText) {
                        val exactEditor=n.isEditable && n.isFocused
                        val textCap=budget.editorUnits
                        addProperty("text",text.observationPrefix(textCap));addProperty("description",desc.observationPrefix(textCap));addProperty("hint",hint.observationPrefix(textCap));addProperty("text_complete",text.length<=textCap);addProperty("description_complete",desc.length<=textCap);addProperty("hint_complete",hint.length<=textCap)
                        if(exactEditor) {
                            addProperty("edit_readback_capacity",textCap)
                            addProperty("text_length_utf16",text.length)
                        }
                    }
                    addProperty("clickable",n.isClickable);addProperty("long_clickable",n.isLongClickable)
                    addProperty("editable",n.isEditable);addProperty("scrollable",n.isScrollable)
                    addProperty("focused",n.isFocused);addProperty("enabled",n.isEnabled)
                    addProperty("selected",n.isSelected);addProperty("checked",n.isChecked)
                    addProperty("checkable",n.isCheckable);addProperty("view_id",n.viewIdResourceName.orEmpty())
                    if(n.isEditable){
                        addProperty("showing_hint",n.isShowingHintText)
                        addProperty("selection_start",n.textSelectionStart)
                        addProperty("selection_end",n.textSelectionEnd)
                        add("input_actions",gson.toJsonTree(n.actionList.map{it.id}))
                    }
                    add("bounds",gson.toJsonTree(listOf(b.left,b.top,b.right,b.bottom)))
                })
            }
        }
        return true
    }
    data class Cursor(val node:AccessibilityNodeInfo,val path:List<Int>,var next:Int=0)
    val stack=java.util.ArrayDeque<Cursor>()
    try {
        if(visit(root,emptyList(),0))stack.addLast(Cursor(root,emptyList()))
        while(stack.isNotEmpty() && !truncated) {
            RequestDeadline.checkTime()
            val cursor=stack.peekLast()
            if(cursor.next>=cursor.node.childCount) {
                stack.removeLast()
                if(cursor.node!==root)cursor.node.recycle()
                continue
            }
            if(android.os.SystemClock.elapsedRealtime()-started>=maxMillis) {
                truncated=true;truncationReason="time";break
            }
            val i=cursor.next++
            val child=cursor.node.getChild(i) ?: continue
            var retained=false
            try {
                val path=cursor.path+i
                if(visit(child,path,path.size)){stack.addLast(Cursor(child,path));retained=true}
            } finally { if(!retained)child.recycle() }
        }
    } finally {
        while(stack.isNotEmpty()) {
            val cursor=stack.removeLast()
            if(cursor.node!==root)cursor.node.recycle()
        }
    }
    val token=java.util.UUID.randomUUID().toString()
    val geometry=window.geometry.json(gson)
    val frame=UiFrame(token,pkg,root.windowId,android.os.SystemClock.elapsedRealtime(),targets,hashUi(signatures.joinToString("|")),geometry.toString(),budget)
    return Pair(JsonObject().apply {
        addProperty("package",pkg);addProperty("window",root.windowId);addProperty("snapshot",token)
        addProperty("truncated",truncated);addProperty("sensitive_fields_omitted",false)
        add("observation_stats",JsonObject().apply{
            addProperty("revision",3);add("budget",gson.toJsonTree(budget.fields()));addProperty("visited",visited);addProperty("visible_targets",targets.size)
            addProperty("max_depth_seen",deepest);addProperty("truncation_reason",truncationReason)
            addProperty("elapsed_ms",android.os.SystemClock.elapsedRealtime()-started)
        })
        add("geometry",geometry)
        add("nodes",nodes)
    },frame)
}
internal fun AccessibilityRuntime.targetAt(root:AccessibilityNodeInfo,path:List<Int>):AccessibilityNodeInfo? {
    var n=AccessibilityNodeInfo.obtain(root)
    for(i in path) {
        val c=n.getChild(i);n.recycle();if(c==null)return null;n=c
    }
    return n
}

// Page the existing immutable observation, preserving the original node IDs.
internal fun AccessibilityRuntime.observationPage(id:String?,data:JsonObject,p:JsonObject):CommandResponse {
    val all=data.getAsJsonArray("nodes")
    val offset=p.get("page_offset")?.asInt ?: 0
    val count=p.get("page_size")?.asInt ?: Int.MAX_VALUE
    if(offset<0 || offset>all.size() || count<=0)return invalidArgument(id,"page_offset","Invalid page range")
    val page=JsonObject()
    for((key,value) in data.entrySet())if(key!="nodes")page.add(key,value)
    val nodes=com.google.gson.JsonArray()
    page.add("nodes",nodes)
    var bytes=gson.toJson(page).toByteArray(Charsets.UTF_8).size
    var next=offset
    while(next<all.size() && nodes.size()<count){
        RequestDeadline.checkTime()
        val node=all[next]
        val n=gson.toJson(node).toByteArray(Charsets.UTF_8).size+1
        // Match the existing 2 MiB client frame envelope, allowing JSON metadata overhead.
        if(bytes+n>1900000 && nodes.size()>0)break
        if(bytes+n>1900000)return CommandResponse.failure(id,FailureCode.OBSERVATION_TOO_LARGE, "Single observation node exceeds transport capacity")
        nodes.add(node);bytes+=n;next++
    }
    page.addProperty("page_offset",offset);page.addProperty("total_nodes",all.size())
    page.addProperty("has_more",next<all.size())
    if(next<all.size())page.addProperty("next_offset",next)
    val partial=data.get("truncated").asBoolean || next<all.size() || offset>0
    return CommandResponse.success(id,page,if(partial) ExecutionStatus.PARTIAL else ExecutionStatus.COMPLETED)
}
