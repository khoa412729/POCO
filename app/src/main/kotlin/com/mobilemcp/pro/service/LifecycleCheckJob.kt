package com.mobilemcp.pro.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal object LifecycleSchedule {
    private const val ID = 51401
    private fun scheduler(c:Context)=c.getSystemService(JobScheduler::class.java)
    private fun prefs(c:Context)=c.getSharedPreferences("application_lifecycle_schedule",Context.MODE_PRIVATE)
    fun schedule(c:Context,p:JsonObject):JsonObject {
        val interval=p.get("interval_ms")?.asLong
        val builder=JobInfo.Builder(ID,ComponentName(c,LifecycleCheckJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        if(interval!=null) {
            needArgument(interval>=JobInfo.getMinPeriodMillis(),"interval_ms")
            builder.setPeriodic(interval).setPersisted(true)
        }
        builder.setExtras(android.os.PersistableBundle().apply {
            putBoolean("deep",p.get("deep")?.asBoolean==true)
            putBoolean("auto_update",p.get("auto_update")?.asBoolean==true)
        })
        val result=scheduler(c).schedule(builder.build())
        return status(c).apply{addProperty("scheduled",result==JobScheduler.RESULT_SUCCESS)}
    }
    fun cancel(c:Context):JsonObject {scheduler(c).cancel(ID);return status(c)}
    fun status(c:Context):JsonObject {
        val job=scheduler(c).getPendingJob(ID)
        return JsonObject().apply {
            addProperty("job_id",ID)
            addProperty("scheduled",job!=null)
            addProperty("periodic",job?.isPeriodic==true)
            if(job?.isPeriodic==true)addProperty("interval_ms",job.intervalMillis)
            prefs(c).getString("last_result",null)?.let{add("last_result",JsonParser.parseString(it))}
        }
    }
    fun record(c:Context,result:JsonObject) {
        result.addProperty("checked_at_ms",System.currentTimeMillis())
        prefs(c).edit().putString("last_result",result.toString()).commit()
    }
}
class LifecycleCheckJob:JobService(){
    private val executor=Executors.newSingleThreadExecutor()
    private var task:Future<*>?=null
    override fun onStartJob(params:JobParameters):Boolean {
        task=executor.submit {
            try {
                val lifecycle=ApplicationLifecycle(applicationContext)
                val auto=params.extras.getBoolean("auto_update")
                val result=if(auto || params.extras.getBoolean("deep")) {
                    lifecycle.reconcileAll(java.io.File(filesDir,"lifecycle-cache").apply{mkdirs()},auto)
                } else lifecycle.checkAll()
                if(!Thread.currentThread().isInterrupted)LifecycleSchedule.record(applicationContext,result)
            } catch(e:Exception) {
                if(!Thread.currentThread().isInterrupted)LifecycleSchedule.record(applicationContext,JsonObject().apply{addProperty("error",e.message?:e.javaClass.simpleName)})
            } finally {
                if(!Thread.currentThread().isInterrupted)jobFinished(params,false)
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {task?.cancel(true);return true}
    override fun onDestroy(){executor.shutdownNow();super.onDestroy()}
}
