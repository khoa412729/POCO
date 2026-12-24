package com.mobilemcp.pro.service

import android.os.SystemClock
import android.util.AtomicFile
import com.google.gson.*
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.model.ExecutionStatus
import java.io.File

/** In-memory notification clock for explicitly observed packages; no UI content retained. */
internal class NativeEventClock {
    private val monitor = Object()
    private val epochs = HashMap<String, Long>()
    fun watch(pkg: String): Long = synchronized(monitor) { epochs.getOrPut(pkg) { 0L } }
    fun epoch(pkg: String): Long = synchronized(monitor) { epochs[pkg] ?: 0L }
    fun release(pkg: String) = synchronized(monitor) { epochs.remove(pkg); Unit }
    fun signal(pkg: String?) {
        if (pkg == null) return
        synchronized(monitor) {
            val old = epochs[pkg] ?: return
            epochs[pkg] = old + 1
            monitor.notifyAll()
        }
    }
    fun await(pkg: String, old: Long, millis: Long): Boolean = synchronized(monitor) {
        if ((epochs[pkg] ?: 0L) == old && millis > 0) monitor.wait(millis)
        (epochs[pkg] ?: 0L) != old
    }
    fun awaitBinding(millis: Long) = synchronized(monitor) {
        if (!MobileAccessibilityService.isRunning && millis > 0) monitor.wait(millis)
    }
    fun wake() = synchronized(monitor) { monitor.notifyAll() }
}

/** Finite authorized native jobs, using the existing verified semantic API.
 * Only receipts and hashes persist. A restarted process never replays an action. */
internal class NativeJobEngine private constructor(
    private val folder: File,
    private val events: NativeEventClock,
    private val app: android.content.Context
) {
    companion object {
        val clock=NativeEventClock()
        @Volatile private var instance:NativeJobEngine?=null
        fun get(context:android.content.Context):NativeJobEngine = instance ?: synchronized(this) {
            val app=context.applicationContext
            instance ?: NativeJobEngine(File(app.filesDir,"native-job-journal"),clock,app).also { instance=it }
        }
    }
    private val monitor=Any()
    private val active=HashSet<String>()
    private val cancelled=HashSet<String>()
    private val gson = Gson()
    private class Stop(val code: String, val detail: String? = null): RuntimeException(code)
    private data class Found(val frame: JsonObject, val node: JsonObject)
    private data class Stats(var observations: Int = 0, var eventWakes: Int = 0, var staleRetries: Int = 0)

    private fun obj(vararg entries: Pair<String, Any?>): JsonObject =
        gson.toJsonTree(entries.toMap()).asJsonObject
    private fun file(id: String) = AtomicFile(File(folder, "$id.json"))
    private fun read(id: String): JsonObject? {
        val f=file(id)
        return try { f.openRead().use { JsonParser.parseReader(it.reader()).asJsonObject } }
        catch(e: java.io.FileNotFoundException) { null }
    }
    private fun write(id: String, r: JsonObject) {
        folder.mkdirs()
        val f=file(id)
        val out=f.startWrite()
        try { out.write(gson.toJson(r).toByteArray(Charsets.UTF_8)); f.finishWrite(out) }
        catch(e: Exception) { f.failWrite(out); throw e }
    }
    private fun save(id: String,r: JsonObject) = synchronized(monitor) {
        if(id in cancelled)r.addProperty("cancel_requested",true)
        r.addProperty("updated_ms",System.currentTimeMillis()); write(id,r)
    }
    private fun status(id: String): JsonObject = synchronized(monitor) {
        val r=read(id) ?: return@synchronized obj("job_id" to id,"state" to "NOT_FOUND")
        if(jobStr(r,"state")=="RUNNING" && id !in active) {
            val recovered=recoveredJobState(jobStr(r,"phase"),r.get("next_step")?.asInt,
                r.get("total")?.asInt,r.getAsJsonArray("receipts")?.size())
            r.addProperty("state",recovered)
            if(recovered!="DONE")r.addProperty("reason","PROCESS_RESTARTED")
            r.addProperty("recovered_ms",System.currentTimeMillis())
            save(id,r)
        }
        r
    }
    fun cancelAll() = synchronized(monitor) {
        for(id in active) cancel(id)
        events.wake()
    }
    fun activeCount() = synchronized(monitor) { active.size }
    private fun cancel(id: String): JsonObject = synchronized(monitor) {
        val r=status(id)
        if(id in active && jobStr(r,"state")=="RUNNING" && cancelled.add(id)) {
            events.wake()
            save(id,r)
        }
        r
    }
    private fun check(id: String,deadline: Long, waitingForUi: Boolean = false) {
        if(Thread.currentThread().isInterrupted || synchronized(monitor){id in cancelled}) throw Stop("CANCELLED")
        if(SystemClock.elapsedRealtime()>=deadline) {
            if(waitingForUi && !MobileAccessibilityService.isRunning)
                throw Stop(RuntimeHealth.bindingCode(RuntimeHealth.accessibilityEnabled(app)))
            throw Stop("DEADLINE")
        }
    }
    // Only steps that need a UI observation wait for a binding. Preserve the
    // original deadline and the same cancellation wakeups as selector waits.
    private fun awaitUi(id: String, deadline: Long): AccessibilityRuntime {
        while (true) {
            check(id,deadline,waitingForUi=true)
            MobileAccessibilityService.runtime?.let { return it }
            events.awaitBinding(minOf(deadline-SystemClock.elapsedRealtime(),200L))
        }
    }
    private fun waitFor(id: String, sel: JsonObject, actionable: String?, deadline: Long, stats: Stats, before: String? = null): Found {
        val pkg=jobPackageName(sel)
        events.watch(pkg)
        try {
            fun observe(params:JsonObject, ui:AccessibilityRuntime):CommandResponse {
                check(id,deadline,waitingForUi=true)
                val left=(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                return app.routeCommand(CommandRequest(null,"ui_observe",params,System.currentTimeMillis()+left),ui)
            }
            while(true) {
                check(id,deadline,waitingForUi=true)
                val epoch=events.epoch(pkg)
                val params=obj("package" to pkg,"include_text" to true)
                val units=maxOf(before.orEmpty().length,jobStr(sel,"text_equals").orEmpty().length,jobStr(sel,"label").orEmpty().length)
                if (units>ObservationBudget().editorUnits) {
                    params.add("observation_budget",obj("editor_units" to units))
                }
                if(sel.has("display_id")) params.addProperty("display_id",jobDisplay(sel))
                val ui=awaitUi(id,deadline)
                val reply=observe(params,ui)
                stats.observations++
                val frame=reply.data
                if(reply.success && frame!=null) {
                    val combined=frame.deepCopy()
                    var page:JsonObject=frame
                    while(jobBool(page,"has_more")==true){
                        check(id,deadline)
                        val next=params.deepCopy()
                        next.addProperty("page_snapshot",jobStr(frame,"snapshot"))
                        next.addProperty("page_offset",page.get("next_offset").asInt)
                        val r=observe(next,ui)
                        if(!r.success || r.data==null)break
                        page=r.data
                        combined.getAsJsonArray("nodes").addAll(page.getAsJsonArray("nodes"))
                    }
                    if(jobBool(page,"has_more")==true)combined.addProperty("truncated",true)
                    val hits=jobMatching(combined,sel,actionable)
                    if(hits.size==1) return Found(frame,hits[0])
                }
                check(id,deadline)
                val remaining=deadline-SystemClock.elapsedRealtime()
                if(events.await(pkg,epoch,minOf(remaining,200L))) stats.eventWakes++
            }
        } finally { events.release(pkg) }
    }
    private fun stepDeadline(deadline: Long, step: JsonObject): Long =
        minOf(deadline,SystemClock.elapsedRealtime()+jobNumber(step,"timeout_ms",STEP_TIMEOUT_MS))

    private fun run(p: JsonObject): JsonObject {
        val id=jobId(p); val steps=jobValidate(p); val budget=jobNumber(p,"budget_ms",JOB_BUDGET_MS)
        val digest=jobDigest(p)
        val started=SystemClock.elapsedRealtime(); val deadline=started+RequestDeadline.remaining(budget)
        val r=synchronized(monitor) {
            val previous=read(id)
            if(previous!=null) {
                val previousDigest=if(previous.has("canonical_plan")) digest else jobDigest(p,legacy=true)
                needState(jobStr(previous,"plan_sha256")==previousDigest,"job_id","This job_id belongs to another plan")
                return status(id)
            }
            val fresh=obj("job_id" to id,"plan_sha256" to digest,"canonical_plan" to true,"state" to "RUNNING","phase" to "PREPARED",
                "total" to steps.size,"next_step" to 0,"created_ms" to System.currentTimeMillis())
            // Said by the client, for the owner's eyes only: a short name for the job and who sent it.
            for(key in listOf("title","sender"))jobStr(p,key)?.trim()?.takeIf { it.isNotEmpty() }?.let { fresh.addProperty(key,it.take(80)) }
            steps.firstNotNullOfOrNull { s -> listOf(s,s.get("target"),s.get("post")).filterIsInstance<JsonObject>().firstNotNullOfOrNull { jobStr(it,"package") } }
                ?.let { fresh.addProperty("app",it) }
            // What each step is, for the owner's list of steps: the action and its app, never what is typed.
            fresh.add("plan",JsonArray().apply { for(s in steps)add(obj("action" to jobStr(s,"action"),"package" to jobStr(s,"package"))) })
            fresh.add("receipts",JsonArray())
            write(id,fresh); active.add(id); fresh
        }
        var dispatched=false
        var stepStats:Stats?=null
        try {
            for((i,s) in steps.withIndex()) {
                dispatched=false
                val kind=jobStr(s,"action")!!
                val post=jobChild(s,"post")
                val until=stepDeadline(deadline,s)
                val stats=Stats(); val t=SystemClock.elapsedRealtime(); stepStats=stats
                check(id,until)
                r.addProperty("phase","PREPARED"); r.addProperty("active_step",i);r.addProperty("active_action",kind);save(id,r)
                // A pre-dispatch rejection of a target that moved after its observation
                // (e.g. an opening transition) is re-observed within the step deadline.
                while(kind!="assert") {
                    val params: JsonObject
                    val command: String
                    if(kind=="open") {
                        command="ui_open"; params=obj("package" to jobPackageName(s))
                        if(s.has("display_id")) params.addProperty("display_id",jobDisplay(s))
                    } else {
                        val target=jobChild(s,"target")
                        val found=waitFor(id,target,kind,until,stats,jobStr(s,"expected_before"))
                        if(kind=="set_text") {
                            if(s.has("expected_before") && (jobActualText(found.node)!=jobStr(s,"expected_before") || jobBool(found.node,"text_complete")!=true))
                                throw Stop("EDITOR_BEFORE_CHANGED")
                        }
                        command="ui_act"
                        params=obj("package" to jobPackageName(target),"snapshot" to jobStr(found.frame,"snapshot"),
                            "node" to jobStr(found.node,"id"),"action" to kind)
                        params.addProperty("display_id",found.frame.getAsJsonObject("geometry")["display_id"].asInt)
                        if(kind=="set_text") params.addProperty("text",jobStr(s,"text"))
                    }
                    // Every mutating job step requires a verified UI postcondition.
                    // Never start a mutation while its observer is unavailable.
                    val ui=awaitUi(id,until)
                    // Cancellation and transition to DISPATCHING have a single ordering.
                    synchronized(monitor) {
                        check(id,until)
                        r.addProperty("phase","DISPATCHING");save(id,r);dispatched=true
                    }
                    val left=(until-SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    val result=app.routeCommand(CommandRequest(null,command,params,System.currentTimeMillis()+left),ui)
                    if(!result.success) {
                        if(result.data?.get("action_dispatched")?.asBoolean == false) {
                            dispatched=false
                            r.addProperty("phase","PREPARED")
                            if(jobRetryStaleTarget(kind,result,until-SystemClock.elapsedRealtime())) {
                                stats.staleRetries++
                                save(id,r)
                                continue
                            }
                            throw Stop(result.code ?: "ACTION_REJECTED",result.error)
                        }
                        throw Stop("ACTION_REJECTED_OR_UNCERTAIN",result.error)
                    }
                    if(kind!="open" && jobStr(result.data ?: JsonObject(),"performed")!=kind) throw Stop("DISPATCH_ACK_MISSING")
                    r.addProperty("phase","AWAITING_POST");save(id,r)
                    break
                }
                waitFor(id,post,null,until,stats)
                r.getAsJsonArray("receipts").add(obj("step" to i,"action" to kind,"post_observed" to true,
                    "dispatch_ack" to (kind!="assert"),"elapsed_ms" to (SystemClock.elapsedRealtime()-t),
                    "observations" to stats.observations,"event_wakes" to stats.eventWakes,
                    "stale_retries" to stats.staleRetries))
                r.addProperty("next_step",i+1);r.remove("active_step");r.remove("active_action");r.addProperty("phase","VERIFIED")
                if(i==steps.lastIndex)r.addProperty("state","DONE")
                save(id,r)
                dispatched=false
            }
            r.addProperty("state","DONE");r.addProperty("phase","VERIFIED")
        } catch(e: Exception) {
            val reason=if(e is Stop) e.code else if(e is InterruptedException) "CANCELLED" else if(e is java.util.concurrent.TimeoutException) "DEADLINE" else "ENGINE_ERROR"
            r.addProperty("state",if(dispatched) "OUTCOME_UNCERTAIN" else if(reason=="CANCELLED") "CANCELLED" else "FAILED")
            r.addProperty("reason",reason)
            (e as? Stop)?.detail?.let { r.addProperty("detail",it.take(200)) }
            stepStats?.takeIf { it.staleRetries > 0 }?.let { r.addProperty("stale_retries",it.staleRetries) }
        } finally {
            synchronized(monitor) {
                r.addProperty("elapsed_ms",SystemClock.elapsedRealtime()-started)
                try { save(id,r) } finally { active.remove(id);cancelled.remove(id) }
            }
        }
        return r
    }
    private fun journalFiles() = folder.listFiles().orEmpty().filter {
        it.isFile && it.extension=="json" && it.nameWithoutExtension.matches(jobIdPattern)
    }
    // List only receipt metadata. Read details individually via job_status.
    fun list(p: JsonObject): JsonObject {
        val offset = p.get("offset")?.asInt ?: 0
        val limit = p.get("limit")?.asInt ?: 50
        needArgument(offset >= 0,"offset");needArgument(limit > 0,"limit")
        val files = journalFiles()
            .map { it.nameWithoutExtension to it.lastModified() }
            .sortedWith(compareByDescending<Pair<String,Long>> { it.second }.thenBy { it.first })
        val rows = files.drop(offset).take(limit).map { (id, _) ->
            runCatching {
                val receipt = status(id)
                JsonObject().apply {
                    for (key in listOf("job_id","state","phase","next_step","total","reason","cancel_requested","created_ms","updated_ms","elapsed_ms","title","sender","app","active_action"))
                        receipt.get(key)?.let { add(key,it) }
                }
            }.getOrElse { obj("job_id" to id, "state" to "UNREADABLE") }
        }
        return obj("total" to files.size, "offset" to offset, "items" to rows,
            "has_more" to (offset + rows.size < files.size))
    }

    fun summary():JsonObject {
        // Don't hold the cancellation lock while reading the entire journal.
        val entries=journalFiles()
        val counts=HashMap<String,Int>()
        for(f in entries)try{
            val r=status(f.name.removeSuffix(".json"))
            val actual=jobStr(r,"state")?:"UNKNOWN"
            counts[actual]=(counts[actual]?:0)+1
        }catch(_:Exception){counts["UNREADABLE"]=(counts["UNREADABLE"]?:0)+1}
        return obj("total" to entries.size,"active" to activeCount(),"states" to counts)
    }
    fun handle(request: CommandRequest): CommandResponse = try {
        val p=request.params ?: throw InvalidArgument("params")
        val data=when(request.command) {
            "job_run" -> run(p)
            "job_status" -> status(jobId(p))
            "job_cancel" -> cancel(jobId(p))
            else -> throw Refusal(FailureCode.UNKNOWN_COMMAND,"command","Unknown job command")
        }
        val state = jobStr(data,"state")
        val status=jobExecutionStatus(state,data.get("next_step")?.asInt ?: 0)
        if(status==ExecutionStatus.FAILED || status==ExecutionStatus.PARTIAL)
            (jobStr(data,"reason") ?: state ?: "UNKNOWN_JOB_STATE").let { CommandResponse.failure(request.id,it,it,data,status) }
        else CommandResponse.success(request.id,data,status)
    } catch(e: Exception) {
        failed(request.id,e,FailureCode.JOB_JOURNAL_UNAVAILABLE,"Native job journal unavailable")
    }
}

