package com.mobilemcp.pro.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.*

private fun JsonObject.str(k:String)=get(k)?.asString.orEmpty()
private fun JsonObject.flag(k:String)=get(k)?.asBoolean==true
private fun Context.automationDisplay(p:JsonObject):Int? =
    ManagedSecondaryDisplay.requestedDisplay(p.get("display_id")?.asInt,
        ManagedSecondaryDisplay.peekId(this,ManagedSecondaryDisplay.ANDROID))
private fun result(id:String?,status:ExecutionStatus=ExecutionStatus.COMPLETED,block:JsonObject.()->Unit):CommandResponse =
    CommandResponse.success(id,JsonObject().apply(block),status)

internal fun AccessibilityRuntime.rootFor(pkg:String,display:Int):Node? {
    if(!attached)return null
    if(display!=0)return virtualEditorRoot(pkg,display)
    val root=service.rootInActiveWindow ?: return null
    if(pkg.isNotBlank() && root.packageName?.toString()!=pkg){root.recycle();return null}
    return root
}

// The paired application owns command execution. A job may pin one UI operation
// to a particular binding, never the whole plan or its durable receipt.
internal fun Context.routeCommand(r:CommandRequest, jobBinding:AccessibilityRuntime? = null):CommandResponse =
    RequestDeadline.run(r.expiresAtMs) { executeCommand(r,jobBinding) }

private fun Context.executeCommand(r:CommandRequest, jobBinding:AccessibilityRuntime?):CommandResponse {
    val p=r.params?:JsonObject()
    val id=r.id
    fun fail(code:FailureCode,s:String)=CommandResponse.failure(id,code,s)
    fun done(block:JsonObject.()->Unit)=result(id,block=block)
    fun binding() = jobBinding ?: MobileAccessibilityService.runtime
    fun missing() = RuntimeHealth.missingBinding(this,id)
    return try {
        when(r.command){
            "ping" -> done{addProperty("pong",true);addProperty("server_time_ms",System.currentTimeMillis())}
            "core_info" -> CommandResponse.success(id,RuntimeHealth.core(this,binding()))
            "open_fixture" -> {
                val input=p.flag("input_lab")
                val target=if(input) com.mobilemcp.pro.NativeInputTestActivity::class.java else com.mobilemcp.pro.TestActivity::class.java
                val intent=Intent(this,target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("input_lab",input).putExtra("gesture_lab",!input && p.flag("gesture_lab"))
                val display=p.get("display_id")?.asInt ?: ManagedSecondaryDisplay.ensure(this,ManagedSecondaryDisplay.ANDROID)
                val options=android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display)
                RequestDeadline.checkTime()
                startActivity(intent,options.toBundle())
                result(id,ExecutionStatus.DISPATCHED){
                    addProperty("launch_requested",target.name);addProperty("outcome_verified",false);addProperty("display_id",display)
                }
            }
            "capability" -> NativeCapabilities.get(this).handle(r)
            "job_run","job_status","job_cancel" -> NativeJobEngine.get(this).handle(r)
            "get_device_info" -> NativeCapabilities.get(this).handle(r.copy(command="capability",params=JsonObject().apply{addProperty("op","device")}))
            "ui_apps" -> {
                val apps=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                    .map{mapOf("package" to it.activityInfo.packageName,"label" to it.loadLabel(packageManager).toString())}
                    .distinctBy{it["package"]}.sortedBy{it["label"]}
                CommandResponse.success(id,NativeCapabilities.objectOf("apps" to apps))
            }
            "ui_current","foreground_package" -> {
                val ui=binding() ?: return missing()
                val display=automationDisplay(p) ?: if(p.str("package").isBlank()) 0 else return fail(FailureCode.WINDOW_UNAVAILABLE, "No accessible app window")
                val root=ui.rootFor(p.str("package"),display) ?: return fail(FailureCode.WINDOW_UNAVAILABLE, "Requested window unavailable or device locked")
                try{done{addProperty("package",root.packageName?.toString());addProperty("window",root.windowId);addProperty("display_id",display)}}finally{root.recycle()}
            }
            "ui_open","open_app" -> {
                val pkg=p.str("package");if(pkg.isBlank())return invalidArgument(id,"package","Missing package")
                var display=automationDisplay(p)
                val already=display?.let { binding()?.rootFor(pkg,it) }
                if(already!=null){already.recycle();return done{addProperty("already_open",true);addProperty("foreground_verified",true);addProperty("opened",pkg);addProperty("display_id",display)}}
                val intent=packageManager.getLaunchIntentForPackage(pkg)?:return fail(FailureCode.APP_NOT_LAUNCHABLE, "No launch activity for $pkg")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                RequestDeadline.checkTime()
                if(jobBinding != null && !jobBinding.attached) return missing()
                if(!p.has("display_id")) {
                    val component=intent.component ?: return fail(FailureCode.APP_NOT_LAUNCHABLE, "No launch component for $pkg")
                    display=ManagedSecondaryDisplay.launch(this,ManagedSecondaryDisplay.ANDROID,pkg,
                        listOf("-a",Intent.ACTION_MAIN,"-c",Intent.CATEGORY_LAUNCHER,"-n",component.flattenToString()))
                } else if(display==0) startActivity(intent)
                else {
                    val requested=display ?: return fail(FailureCode.DISPLAY_UNAVAILABLE, "Requested display unavailable")
                    val dm=getSystemService(android.hardware.display.DisplayManager::class.java)
                    if(dm.getDisplay(requested)==null)return fail(FailureCode.DISPLAY_UNAVAILABLE, "Requested display unavailable")
                    if(!getSystemService(android.app.ActivityManager::class.java).isActivityStartAllowedOnDisplay(this,requested,intent))
                        return fail(FailureCode.DISPLAY_NOT_ALLOWED, "Android does not allow this activity on requested display")
                    val options=android.app.ActivityOptions.makeBasic().setLaunchDisplayId(requested)
                    RequestDeadline.checkTime()
                    if(jobBinding != null && !jobBinding.attached) return missing()
                    startActivity(intent,options.toBundle())
                }
                val duration=p.get("wait_ms")?.asLong?:1500L
                val start=SystemClock.elapsedRealtime();var verified=false
                do{
                    val ui=binding() ?: break
                    val root=ui.rootFor(pkg,display)
                    if(root!=null){root.recycle();verified=true;break}
                    val remaining=RequestDeadline.remaining((duration-(SystemClock.elapsedRealtime()-start)).coerceAtLeast(0L))
                    if(!ui.attached || remaining<=0)break
                    synchronized(ui.uiChange){ui.uiChange.wait(minOf(remaining,100L))}
                }while(true)
                result(id,if(verified)ExecutionStatus.COMPLETED else ExecutionStatus.DISPATCHED){
                    addProperty("launch_requested",pkg);addProperty("foreground_verified",verified);addProperty("display_id",display)
                    if(verified)addProperty("opened",pkg)
                }
            }
            "ui_install_apk" -> {
                // Staged APKs use the same integrity-checked native installer as capability/apk_install.
                if(p.has("name") || p.has("sha256") || p.has("package")){
                    val args=p.deepCopy().apply{addProperty("op","apk_install")}
                    return NativeCapabilities.get(this).handle(r.copy(command="capability",params=args))
                }
                startActivity(Intent(this,com.mobilemcp.pro.ApkInstallerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                result(id,ExecutionStatus.DISPATCHED){addProperty("launch_requested",true)}
            }
            "ui_observe","get_ui_tree","ui_act","ui_screenshot","screenshot" -> {
                val ui=binding()?.takeIf { it.attached } ?: return missing()
                ui.executeUi(r,p)
            }
            "press_key" -> {
                val display=automationDisplay(p) ?: return fail(FailureCode.DISPLAY_UNAVAILABLE, "No isolated display session")
                globalKey(id,p.str("key"),display,if(display==0) binding() else null)
            }
            else -> fail(FailureCode.UNKNOWN_COMMAND, "Unknown command: "+r.command)
        }
    }catch(e:Exception){failed(id,e)}
}

private fun Context.globalKey(id:String?,key:String,display:Int,owner:AccessibilityRuntime?):CommandResponse {
    if (owner != null && !owner.attached) return RuntimeHealth.missingBinding(this,id)
    if(display!=0) {
        if(ManagedSecondaryDisplay.navigate(this,display,key))
            return result(id,ExecutionStatus.DISPATCHED){addProperty("performed",key);addProperty("display_id",display);addProperty("outcome_verified",false)}
        return CommandResponse.failure(id,FailureCode.KEY_UNAVAILABLE, "Android has no display-scoped action for this navigation key")
    }
    val action=when(key){
        "back"->AccessibilityService.GLOBAL_ACTION_BACK
        "home"->AccessibilityService.GLOBAL_ACTION_HOME
        "recents","recent"->AccessibilityService.GLOBAL_ACTION_RECENTS
        "notifications"->AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        "quick_settings"->AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        else->return invalidArgument(id,"key","Unknown navigation key")
    }
    val service=owner?.takeIf { it.attached }?.service ?: return RuntimeHealth.missingBinding(this,id)
    return if(service.performGlobalAction(action))result(id,ExecutionStatus.DISPATCHED){addProperty("performed",key);addProperty("outcome_verified",false)}
    else CommandResponse.failure(id,FailureCode.KEY_REJECTED, "Android rejected global action")
}

// Only a fresh, read-only observation may follow an activity transition.
// A page, gesture, screenshot or semantic action is bound to its original frame.
private fun AccessibilityRuntime.observeWindow(id: String?, p: JsonObject, pkg: String, display: Int): CommandResponse {
    val budget = observationBudget(p)
    val started = SystemClock.elapsedRealtime()
    fun remaining() = RequestDeadline.remaining(
        (budget.maxMillis - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0L))
    do {
        RequestDeadline.checkTime()
        val epoch = uiEpoch
        val window = resolveUiWindow(pkg, display)
            ?: return CommandResponse.failure(id, FailureCode.WINDOW_UNAVAILABLE, "Requested window unavailable")
        val sample = try {
            stableObservation(display, window.geometry,
                read = { snapshot(window, p.flag("include_text"), budget, started) },
                recheck = { currentGeometry(pkg, display) })
        } finally {
            window.root.recycle()
        }
        if (!attached) return CommandResponse.failure(id, FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
        if (sample != null) {
            RequestDeadline.checkTime()
            val (data, frame) = sample
            val page = observationPage(id, data, p)
            if (page.success && !publish(display, frame, data))
                return CommandResponse.failure(id, FailureCode.WINDOW_UNAVAILABLE, "Requested window unavailable")
            return page
        }
        // Share the original observation and request budgets across attempts.
        // A notification received during traversal already satisfies the wait.
        synchronized(uiChange) {
            val waitMs = minOf(remaining(), 100L)
            if (uiEpoch == epoch && waitMs > 0) uiChange.wait(waitMs)
        }
    } while (remaining() > 0)
    return CommandResponse.failure(id, FailureCode.GEOMETRY_UNAVAILABLE, "Window geometry unavailable")
}

private fun AccessibilityRuntime.executeUi(r:CommandRequest,p:JsonObject):CommandResponse {
    val id=r.id
    // Only paths that have not called Android may issue this receipt.
    // stale_target marks only a target that moved or refreshed since its observation.
    fun fail(code:FailureCode,s:String,stale:Boolean=false,argument:String?=null)=CommandResponse.failure(id,code,s,JsonObject().apply{
        addProperty("action_dispatched",false)
        if(stale)addProperty("stale_target",true)
        argument?.let{addProperty("argument",it)}
    })
    fun fail(why:Reason,stale:Boolean=false)=fail(why.code,why.message,stale)
    fun wrong(argument:String,s:String)=fail(FailureCode.INVALID_ARGUMENT,s,argument=argument)
    val display=automationDisplay(p) ?: return fail(FailureCode.DISPLAY_UNAVAILABLE, "No isolated display session")
    val pkg=p.str("package")
    val observe=r.command in setOf("ui_observe","get_ui_tree")
    if (observe && !p.has("page_snapshot")) return observeWindow(id,p,pkg,display)
    val window=resolveUiWindow(pkg,display)?:return fail(FailureCode.WINDOW_UNAVAILABLE, "Requested window unavailable")
    val root=window.root
    try{
        if (!window.geometry.validFor(display)) return fail(FailureCode.GEOMETRY_UNAVAILABLE, "Window geometry unavailable")
        val actual=root.packageName?.toString().orEmpty()
        val capture=r.command in setOf("ui_screenshot","screenshot")
        if(observe){
            val (frame, data) = observations[display] ?: return fail(FailureCode.OBSERVATION_UNAVAILABLE, "Observation unavailable")
            if(frame.token!=p.str("page_snapshot")||frame.pkg!=actual||frame.window!=root.windowId)return fail(FailureCode.OBSERVATION_UNAVAILABLE, "Observation unavailable")
            if (display != 0 && geometryMismatch(frame,window.geometry.json(gson).toString()) != null)
                return fail(FailureCode.OBSERVATION_UNAVAILABLE, "Observation unavailable")
            return observationPage(id,data,p)
        }
        val action=p.str("action");val effect=p.str("effect")
        val navigation=isNavigationAction(action)
        if(pkg.isBlank())return wrong("package","Target package required for interaction")
        val frame = observations[display]?.first ?: return fail(FailureCode.OBSERVATION_CHANGED, "Target observation changed",true)
        observationMismatch(frame,p.str("snapshot"),actual,root.windowId)?.let { return fail(it,true) }
        geometryMismatch(frame,window.geometry.json(gson).toString())?.let { return fail(it,true) }
        if(capture){
            val fresh=stableObservation(display,window.geometry,
                read={snapshot(window,false,frame.budget).second},
                recheck={currentGeometry(actual,display)}) ?: return fail(FailureCode.GEOMETRY_CHANGED, "Window geometry changed")
            return captureAppWindow(fresh,id,display)
        }
        if(navigation){
            return globalKey(id,action,display,this)
        }
        if(action.endsWith("_xy")){
            val fresh=stableObservation(display,window.geometry,
                read={snapshot(window,false,frame.budget).second},
                recheck={currentGeometry(actual,display)}) ?: return fail(FailureCode.GEOMETRY_CHANGED, "Window geometry changed")
            gestureFrameError(frame,fresh)?.let { return fail(it) }
            if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
            val answer=gesture(id,p,frame,display)
            observations.remove(display)
            return answer
        }
        val target=frame.targets[p.str("node")]?:return fail(FailureCode.NODE_NOT_OBSERVED, "Node not in observation",true)
        val n=targetAt(root,target.path)?:return fail(FailureCode.NODE_GONE, "Node no longer exists",true)
        try{
            nodeStateError(n,target,actual)?.let { (reason,moved) -> return fail(reason,moved) }
            var verified=false
            var nativeReadback:Boolean?=null
            var accessibilityReadback:Boolean?=null
            RequestDeadline.checkTime()
            if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
            val accepted=when(action){
                "click"->n.performAction(Node.ACTION_CLICK)
                "long_click"->n.performAction(Node.ACTION_LONG_CLICK)
                "scroll_forward"->n.performAction(Node.ACTION_SCROLL_FORWARD)
                "scroll_backward"->n.performAction(Node.ACTION_SCROLL_BACKWARD)
                "scroll_up"->n.performAction(Node.AccessibilityAction.ACTION_SCROLL_UP.id)
                "scroll_down"->n.performAction(Node.AccessibilityAction.ACTION_SCROLL_DOWN.id)
                "scroll_left"->n.performAction(Node.AccessibilityAction.ACTION_SCROLL_LEFT.id)
                "scroll_right"->n.performAction(Node.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
                "focus_input"->{if(effect!="edit")return wrong("effect","Edit intent required");if(!n.isEditable)return fail(FailureCode.EDITOR_REQUIRED, "Editable target required");val a=n.performAction(Node.ACTION_FOCUS);verified=a&&n.refresh()&&n.isFocused;a}
                "set_text"->{
                    if(effect!="edit")return wrong("effect","Edit intent required")
                    if(!n.isEditable)return fail(FailureCode.EDITOR_REQUIRED, "Editable target required")
                    val text=p.str("text")
                    val a=n.performAction(Node.ACTION_SET_TEXT,Bundle().apply{putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)})
                    if(a){
                        val start=SystemClock.elapsedRealtime()
                        do{
                            if(!n.refresh()||sensitive(n)||!n.isEditable||n.windowId!=frame.window||n.packageName?.toString()!=actual)break
                            verified=n.editorValue()==text
                            if(verified||SystemClock.elapsedRealtime()-start>=500)break
                            val waitMs=RequestDeadline.remaining(50)
                            if(waitMs==0L)break
                            synchronized(uiChange){uiChange.wait(waitMs)}
                        }while(true)
                    };accessibilityReadback=verified;a
                }
                "select_text"->{
                    if(effect!="edit")return wrong("effect","Edit intent required")
                    if(!n.isEditable||!n.isFocused)return fail(FailureCode.EDITOR_REQUIRED, "Focused editor required")
                    val start=capNumber(p,"start").toInt();val end=capNumber(p,"end").toInt()
                    val current=n.editorValue()
                    if(start>end||!current.isEditorBoundary(start)||!current.isEditorBoundary(end))return wrong("start","Invalid UTF-16 selection")
                    val a=n.performAction(Node.ACTION_SET_SELECTION,Bundle().apply{putInt(Node.ACTION_ARGUMENT_SELECTION_START_INT,start);putInt(Node.ACTION_ARGUMENT_SELECTION_END_INT,end)})
                    verified=a&&n.refresh()&&n.isFocused&&!sensitive(n)&&n.editorValue()==current&&n.textSelectionStart==start&&n.textSelectionEnd==end
                    accessibilityReadback=verified;a
                }
                "commit_input","ime_search","input_key"->{
                    if(Build.VERSION.SDK_INT<33||!n.isEditable||!n.isFocused)return fail(FailureCode.INPUT_UNAVAILABLE, "Android input connection unavailable")
                    val original=n.editorValue()
                    val start=n.textSelectionStart;val end=n.textSelectionEnd
                    if(start>end||!original.isEditorBoundary(start)||!original.isEditorBoundary(end))return fail(FailureCode.SELECTION_UNAVAILABLE, "Editor selection unavailable")
                    fun valid()=focusedEditorMatches(n,frame,display,original,start,end)
                    val (binding,reason)=awaitVerifiedBinding(actual,original,start,end,::valid)
                    if(binding==null)return fail(reason!!)
                    if(!valid()||inputGeneration.get()!=binding.generation)return fail(FailureCode.INPUT_CHANGED, "Input binding changed; no dispatch")
                    RequestDeadline.checkTime()
                    if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
                    val conn=binding.connection
                    when(action){
                        "ime_search"->{
                            if(effect!="navigate"||original.isBlank()||p.str("expected_query")!=original||!binding.standardSearch())return fail(FailureCode.SEARCH_UNAVAILABLE, "Editor does not advertise Search")
                            conn.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                        }
                        "commit_input"->{
                            if(effect!="edit")return wrong("effect","Edit intent required")
                            val text=p.str("text");val wanted=original.substring(0,start)+text+original.substring(end);val pos=start+text.length
                            nativeDispatches.incrementAndGet();conn.commitText(text,1,null)
                            val (ime,editor)=verifyCommittedText(binding,wanted,pos) {
                                focusedEditorMatches(n,frame,display,wanted,pos,pos)
                            }
                            nativeReadback=ime;accessibilityReadback=editor;verified=ime&&editor
                        }
                        else->{
                            if(effect!="edit")return wrong("effect","Edit intent required")
                            val key=when(p.str("key")){
                                "left"->android.view.KeyEvent.KEYCODE_DPAD_LEFT
                                "right"->android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                                "backspace"->android.view.KeyEvent.KEYCODE_DEL
                                else->return wrong("key","Unsupported editing key")
                            }
                            val now=SystemClock.uptimeMillis()
                            for(phase in listOf(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.ACTION_UP))
                                conn.sendKeyEvent(android.view.KeyEvent(now,now,phase,key,0))
                        }
                    };true
                }
                "copy_text"->{
                    if(effect!="copy")return wrong("effect","Copy intent required")
                    val text=n.text?.toString()?:n.contentDescription?.toString()?:return fail(FailureCode.NO_TEXT, "No text")
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("POCO",text));true
                }
                else->return fail(FailureCode.UNKNOWN_COMMAND, "Unknown action: $action")
            }
            observations.remove(display)
            return if(accepted)result(id,if(verified)ExecutionStatus.COMPLETED else ExecutionStatus.DISPATCHED){
                addProperty("performed",action);addProperty("outcome_verified",verified);addProperty("display_id",display)
                addProperty("action_dispatched",true)
                nativeReadback?.let{addProperty("native_readback_verified",it)}
                accessibilityReadback?.let{addProperty("accessibility_readback_verified",it)}
            }else CommandResponse.failure(id,FailureCode.ACTION_REJECTED, "Android rejected action")
        }finally{n.recycle()}
    }finally{root.recycle()}
}

private fun AccessibilityRuntime.gesture(id:String?,p:JsonObject,frame:UiFrame,display:Int):CommandResponse {
    fun fail(code:FailureCode,s:String)=CommandResponse.failure(id,code,s)
    val geo=com.google.gson.JsonParser.parseString(frame.geometry).asJsonObject
    if(!geo.flag("window_bounds_verified"))return fail(FailureCode.GEOMETRY_UNAVAILABLE, "Window bounds unavailable")
    val b=geo.getAsJsonArray("window_bounds")
    fun point(x:Float,y:Float):Pair<Float,Float>{
        require(x.isFinite()&&y.isFinite()&&x>=b[0].asInt&&x<b[2].asInt&&y>=b[1].asInt&&y<b[3].asInt){"Point outside window"}
        return Pair(x,y)
    }
    fun xy(kx:String,ky:String)=point(capNumber(p,kx).toFloat(),capNumber(p,ky).toFloat())
    val builder=GestureDescription.Builder().setDisplayId(display)
    var total=0L
    fun stroke(points:List<Pair<Float,Float>>,start:Long,duration:Long){
        require(points.isNotEmpty()&&start>=0&&duration>0&&start<=GestureDescription.getMaxGestureDuration()-duration)
        val path=Path().apply{moveTo(points[0].first,points[0].second);for(pt in points.drop(1))lineTo(pt.first,pt.second)}
        builder.addStroke(GestureDescription.StrokeDescription(path,start,duration));total=maxOf(total,start+duration)
    }
    val action=p.str("action");val duration=p.get("duration")?.asLong?:when(action){"tap_xy"->75L;"long_xy"->650L;else->320L}
    if(action=="gesture_paths_xy"){
        for(s in p.getAsJsonArray("strokes")?:throw InvalidArgument("strokes")){
            val obj=s.asJsonObject
            stroke(obj.getAsJsonArray("points").map{point(it.asJsonArray[0].asFloat,it.asJsonArray[1].asFloat)},obj.get("start_ms")?.asLong?:0,obj.get("duration_ms").asLong)
        }
    }else{
        val a=xy("x","y")
        when(action){
            "tap_xy","long_xy"->stroke(listOf(a),0,duration)
            "swipe_xy"->stroke(listOf(a,xy("end_x","end_y")),0,duration)
            "double_tap_xy"->{stroke(listOf(a),0,duration);stroke(listOf(a),duration+(p.get("interval_ms")?.asLong?:80L),duration)}
            "pinch_xy"->{
                val start=capNumber(p,"start_radius").toFloat();val end=capNumber(p,"end_radius").toFloat()
                for(sign in listOf(-1,1))stroke(listOf(point(a.first+sign*start,a.second),point(a.first+sign*end,a.second)),0,duration)
            }
            "rotate_xy"->{
                val radius=capNumber(p,"radius").toFloat();val degrees=capNumber(p,"degrees")
                val steps=maxOf(2,kotlin.math.ceil(kotlin.math.abs(degrees)/5).toInt())
                for(offset in listOf(0.0,Math.PI))stroke((0..steps).map{i->val angle=offset+Math.toRadians(degrees*i/steps);point(a.first+radius*kotlin.math.cos(angle).toFloat(),a.second+radius*kotlin.math.sin(angle).toFloat())},0,duration)
            }
            else->return fail(FailureCode.UNKNOWN_COMMAND, "Unknown gesture")
        }
    }
    val pending = PendingCallback<Boolean> {}
    callbacks.add(pending)
    val completed = try {
        RequestDeadline.checkTime()
        if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
        val accepted = service.dispatchGesture(builder.build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = pending.deliver(true)
            override fun onCancelled(g: GestureDescription?) = pending.deliver(false)
        }, null)
        if (!accepted) return fail(FailureCode.GESTURE_REJECTED, "Android rejected gesture")
        pending.take(RequestDeadline.remaining(total + 5000))
    } finally {
        callbacks.remove(pending)
        pending.close()
    }
    if (completed == false) return fail(FailureCode.GESTURE_CANCELLED, "Android cancelled gesture")
    // A detached binding cannot confirm an input that Android already accepted.
    val received = completed == true
    return result(id,if(received)ExecutionStatus.COMPLETED else ExecutionStatus.PENDING){addProperty("performed",action);addProperty("gesture_completed",received);addProperty("outcome_verified",false)}
}
