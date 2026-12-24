package com.mobilemcp.pro.service
import android.content.Context
import com.google.gson.*

internal class ReleaseHealth(context:Context) {
    private val health=context.getSharedPreferences("application_lifecycle_health",Context.MODE_PRIVATE)
    private fun str(p:JsonObject,k:String)=p.get(k)?.takeUnless{it.isJsonNull}?.asString
    private fun obj(vararg v:Pair<String,Any?>)=NativeCapabilities.objectOf(*v)
    fun previousTag(pkg:String)=health.getString(pkg,null)?.let{str(JsonParser.parseString(it).asJsonObject,"last_tag")}
    fun record(pkg:String,release:JsonObject?,error:Exception?){
        // Stopped halfway, so nothing was learnt about the source.
        if(error is InterruptedException || error is java.io.InterruptedIOException && error !is java.net.SocketTimeoutException)return
        synchronized(health){
            val now=System.currentTimeMillis()
            val old=health.getString(pkg,null)?.let{JsonParser.parseString(it).asJsonObject}?:JsonObject()
            old.addProperty("last_check_ms",now)
            if(error!=null){
                old.addProperty("consecutive_failed_checks",(old.get("consecutive_failed_checks")?.asInt?:0)+1)
                old.addProperty("last_error",error.message?:error.javaClass.simpleName)
            }else if(release!=null){
                old.addProperty("last_success_ms",now)
                old.addProperty("consecutive_failed_checks",0);old.remove("last_error")
                val tag=str(release,"tag")
                if(tag!=str(old,"last_tag") || !old.has("version_changed_at_ms"))old.addProperty("version_changed_at_ms",now)
                old.addProperty("last_tag",tag)
                old.addProperty("published_at",str(release,"published_at"))
                old.add("filtered_release_count",release.get("filtered_release_count"))
                old.add("archived",release.get("archived"))
                old.add("repository_renamed",release.get("repository_renamed"))
                old.add("canonical_source",release.get("source"))
            }
            health.edit().putString(pkg,old.toString()).apply()
        }
    }
    fun report(p:JsonObject,tracked:Set<String>):JsonObject{
        val now=System.currentTimeMillis()
        val requested=str(p,"package")
        val packages=if(requested==null)tracked.sorted() else listOf(requested)
        return obj("results" to packages.map{pkg->
            val h=health.getString(pkg,null)?.let{JsonParser.parseString(it).asJsonObject}?:JsonObject()
            h.addProperty("package",pkg)
            h.addProperty("state",if(!h.has("last_check_ms"))"NOT_CHECKED" else if((h.get("consecutive_failed_checks")?.asInt?:0)>0)"CHECK_FAILED" else "CHECK_OK")
            str(h,"published_at")?.let{date->try{h.addProperty("release_age_days",(now-java.time.Instant.parse(date).toEpochMilli())/86400000L)}catch(_:Exception){}}
            h.get("version_changed_at_ms")?.let{h.addProperty("version_age_days",(now-it.asLong)/86400000L)}
            val reasons=JsonArray()
            for((threshold,field,reason) in listOf(Triple("stale_release_days","release_age_days","staleRelease"),
                Triple("stale_version_days","version_age_days","staleVersion"),Triple("failed_checks_count","consecutive_failed_checks","failedChecks"),
                Triple("filtered_releases_count","filtered_release_count","filteredReleases"))){
                val limit=p.get(threshold)?.takeUnless{it.isJsonNull}?.asLong
                val actual=h.get(field)?.takeUnless{it.isJsonNull}?.asLong
                if(limit!=null && limit>0 && actual!=null && actual>=limit)reasons.add(reason)
            }
            if(h.get("archived")?.takeUnless{it.isJsonNull}?.asBoolean==true)reasons.add("archived")
            h.add("reasons",reasons)
            h
        })
    }
}
