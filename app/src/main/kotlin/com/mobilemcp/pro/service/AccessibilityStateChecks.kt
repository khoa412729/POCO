package com.mobilemcp.pro.service

import android.view.accessibility.AccessibilityNodeInfo as Node
import com.mobilemcp.pro.model.FailureCode

/** Why a target was refused before Android was asked. */
internal class Reason(val code:FailureCode,val message:String)
/** Observation consistency checks. No dispatch, retries or authorization decisions. */
internal fun observationMismatch(frame:UiFrame,token:String,actual:String,window:Int):Reason? =
    if(frame.token!=token||frame.pkg!=actual||frame.window!=window) Reason(FailureCode.OBSERVATION_CHANGED,"Target observation changed") else null
internal fun geometryMismatch(frame:UiFrame,geometry:String):Reason? =
    if(frame.geometry!=geometry) Reason(FailureCode.GEOMETRY_CHANGED,"Window geometry changed") else null
internal fun gestureFrameError(frame:UiFrame,fresh:UiFrame):Reason? =
    if(!fresh.complete||fresh.sensitive||!frame.complete||fresh.fingerprint!=frame.fingerprint) Reason(FailureCode.SCREEN_CHANGED,"Screen changed or incomplete") else null
/** One refresh. Null when current; otherwise the rejection and whether the node only moved. */
internal fun AccessibilityRuntime.nodeStateError(n:Node,target:UiTarget,actual:String):Pair<Reason,Boolean>? {
    if(!n.refresh()||sensitive(n)||!n.isVisibleToUser||!n.isEnabled||n.packageName?.toString()!=actual)
        return Reason(FailureCode.NODE_CHANGED,"Node changed") to false
    if(signature(n)==target.signature) return null
    return Reason(FailureCode.NODE_CHANGED,"Node changed") to (nodeState(n)==target.state)
}
