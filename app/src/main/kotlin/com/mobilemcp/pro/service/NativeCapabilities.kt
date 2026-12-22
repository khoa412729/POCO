package com.mobilemcp.pro.service

import android.app.*
import android.content.*
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.*
import android.os.*
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Base64
import androidx.core.content.FileProvider
import com.google.gson.*
import com.mobilemcp.pro.model.*
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** No payload collection; the callback is only an advisory connectivity generation. */
internal object NativeNetworkClock {
    private val generation=AtomicLong(0)
    private var callback: ConnectivityManager.NetworkCallback?=null
    @Synchronized fun start(context: Context) {
        if(callback!=null)return
        val cm=context.getSystemService(ConnectivityManager::class.java)
        val cb=object:ConnectivityManager.NetworkCallback(){
            override fun onAvailable(network: Network){generation.incrementAndGet()}
            override fun onLost(network: Network){generation.incrementAndGet()}
            override fun onCapabilitiesChanged(network:Network, capabilities:NetworkCapabilities){generation.incrementAndGet()}
        }
        try { cm.registerDefaultNetworkCallback(cb);callback=cb } catch(_:Exception){}
    }
    @Synchronized fun stop(context: Context){
        callback?.let{try{context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it)}catch(_:Exception){}}
        callback=null
    }
    fun epoch()=generation.get()
}

/** Explicit, authenticated operations; file bridge lives in app-private storage. */
internal class NativeCapabilities(private val context:Context, private val jobs:()->JsonObject) {
    companion object {
        @Volatile private var shared:NativeCapabilities?=null
        fun get(c:Context):NativeCapabilities = shared ?: synchronized(this) {
            val app=c.applicationContext
            shared ?: NativeCapabilities(app) {
                NativeJobEngine.get(app).summary()
            }.also { shared=it }
        }
        private val gson=Gson()
        val operations=setOf("catalog","computing","connectivity","device","network","audio_get","audio_set","intent_view","intent_settings","file_begin","file_chunk","file_finish","file_info","file_read","file_list","file_remove","file_share","tree_list","tree_import","tree_export","image_info","image_thumbnail","image_ocr","notifications","notification_reply","media_list","media_control","jobs","job_list","apk_install","apk_status","apk_install_info","apk_release","apk_download","apk_inspect","apk_track","apk_tracked","apk_untrack","apk_check","apk_check_all","apk_install_set","apk_select","apk_prepare","apk_unpack","apk_schedule","apk_schedule_status","apk_schedule_cancel","apk_reconcile","apk_reconcile_all","apk_update","apk_external_install","apk_install_archive","apk_import_sources","apk_export_sources","apk_sessions","apk_open_confirmation","apk_cancel_session","apk_external_handlers","apk_installer_connection","apk_install_shizuku","apk_install_embedded","apk_install_adb","embedded_shell_status","embedded_shell_probe","adb_status","adb_connect","adb_disconnect","adb_probe","apk_fixture_inspect","apk_source_search","apk_community_config","apk_update_health")
        private val fileLock=Any()
        fun objectOf(vararg values:Pair<String,Any?>):JsonObject=gson.toJsonTree(values.toMap()).asJsonObject
        fun accessGranted(c:Context)=c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c,PilotNotificationService::class.java))
        fun treeUri(c:Context):Uri? {
            val s=c.getSharedPreferences("native_capabilities",Context.MODE_PRIVATE).getString("tree_uri",null)?:return null
            val u=Uri.parse(s)
            return if(c.contentResolver.persistedUriPermissions.any{it.uri==u && it.isReadPermission})u else null
        }
        fun rememberTree(c:Context,u:Uri,flags:Int) {
            val grant=flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            require(grant and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0 && DocumentsContract.isTreeUri(u))
            c.contentResolver.takePersistableUriPermission(u,grant)
            val previous=treeUri(c)
            c.getSharedPreferences("native_capabilities",Context.MODE_PRIVATE).edit().putString("tree_uri",u.toString()).apply()
            if(previous!=null && previous!=u) {
                val old=c.contentResolver.persistedUriPermissions.firstOrNull{it.uri==previous}
                if(old!=null)try{c.contentResolver.releasePersistableUriPermission(previous,
                    (if(old.isReadPermission)Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if(old.isWritePermission)Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))}catch(_:Exception){}
            }
        }
    }
    private val lifecycle=ApplicationLifecycle(context)
    private fun root()=File(context.filesDir,"bridge").apply{mkdirs()}
    private fun staged()=File(context.filesDir,"bridge-staging").apply{mkdirs()}
    private fun file(n:String):File=File(root(),n).also{require(capValidFilename(n));require(it.canonicalFile.parentFile==root().canonicalFile)}
    private fun stage(id:String)=File(staged(),id+".part").also{require(capTransferPattern.matches(id))}
    private fun meta(id:String)=File(staged(),id+".json").also{require(capTransferPattern.matches(id))}
    private fun hash(f:File)=BridgeStreams.hash(f)
    private fun info(f:File):JsonObject { require(f.isFile);return objectOf("name" to f.name,"size" to f.length(),"sha256" to hash(f)) }
    private fun metaRead(id:String)=JsonParser.parseString(meta(id).readText()).asJsonObject
    private fun writeBegin(p:JsonObject):JsonObject {
        val id=capTransferId(p);val n=capName(p);val size=capLong(p,"size");val hash=capDigest(p)
        require(size>=0)
        val m=objectOf("name" to n,"size" to size,"sha256" to hash)
        val f=file(n)
        // A partial transfer cannot be rebound to an unrelated completed object.
        val pending=meta(id).exists()
        if(pending) require(metaRead(id)==m)
        if(f.exists()){val i=info(f);require(i.get("size").asLong==size && i.get("sha256").asString==hash);return objectOf("state" to "DONE","offset" to size)}
        if(!pending){
            require(!stage(id).exists())
            val journal=android.util.AtomicFile(meta(id))
            val out=journal.startWrite()
            try { out.write(gson.toJson(m).toByteArray()); journal.finishWrite(out) }
            catch(e:Exception){journal.failWrite(out);throw e}
        }
        if(!stage(id).exists())check(stage(id).createNewFile())
        return objectOf("state" to "READY","offset" to stage(id).length())
    }
    private fun chunk(p:JsonObject):JsonObject {
        val id=capTransferId(p);val m=metaRead(id);val f=stage(id);require(f.isFile)
        val offset=capLong(p,"offset");val data=Base64.decode(capString(p,"data_b64"),Base64.NO_WRAP)
        require(data.isNotEmpty() && data.size<=32768 && offset>=0 && offset<=m.get("size").asLong-data.size)
        RandomAccessFile(f,"rw").use{out->
            if(offset<out.length()){
                require(offset+data.size<=out.length())
                out.seek(offset);val old=ByteArray(data.size);out.readFully(old);require(MessageDigest.isEqual(old,data))
            }else{require(offset==out.length());out.seek(offset);out.write(data);out.fd.sync()}
            return objectOf("offset" to out.length(),"accepted" to true)
        }
    }
    private fun finish(p:JsonObject):JsonObject {
        val id=capTransferId(p);val m=metaRead(id);val f=stage(id);val dst=file(m.get("name").asString)
        if(dst.exists()){
            val receipt=info(dst)
            require(receipt==m)
            if(f.exists())check(f.delete())
            return receipt
        }
        require(f.isFile && f.length()==m.get("size").asLong && hash(f)==m.get("sha256").asString)
        RequestDeadline.checkTime()
        check(f.renameTo(dst))
        return m
    }
    private fun removeFile(p:JsonObject):JsonObject {
        val f=file(capName(p))
        require(f.isFile)
        // The digest stays an optional compare-and-delete: when given it must match the file.
        if(p.has("sha256"))require(hash(f)==capDigest(p))
        RequestDeadline.checkTime()
        val removed=f.delete()
        if(removed) staged().listFiles()?.forEach { item ->
            val id=item.name.removeSuffix(".json")
            if(item.extension=="json" && capTransferPattern.matches(id) && !stage(id).exists() &&
                runCatching { metaRead(id).get("name").asString }.getOrNull()==f.name) item.delete()
        }
        return objectOf("removed" to removed,"verified" to !f.exists())
    }
    private fun readFile(p:JsonObject):JsonObject {
        val f=file(capName(p));require(f.isFile)
        val off=capLong(p,"offset");val len=capLong(p,"length");require(off>=0 && off<=f.length() && len in 1..32768)
        RandomAccessFile(f,"r").use{r->r.seek(off);val b=ByteArray(minOf(len,f.length()-off).toInt());r.readFully(b)
            return objectOf("offset" to off,"length" to b.size,"next" to off+b.size,"eof" to (off+b.size==f.length()),"data_b64" to Base64.encodeToString(b,Base64.NO_WRAP))}
    }
    private fun tree():Uri=treeUri(context)?:throw SecurityException("Select a folder in AI Connector first")
    private data class Doc(val id:String,val name:String,val mime:String,val size:Long)
    private fun children(u:Uri):List<Doc>{
        val cr=context.contentResolver;val id=DocumentsContract.getTreeDocumentId(u)
        val list=ArrayList<Doc>()
        val cols=arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE)
        cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(u,id),cols,null,null,null)?.use{c->
            while(c.moveToNext())list.add(Doc(c.getString(0),c.getString(1),c.getString(2),if(c.isNull(3)) -1 else c.getLong(3)))
        }?:throw IOException("Folder not accessible")
        return list
    }
    private fun importTree(p:JsonObject):JsonObject {
        val u=tree();val source=capString(p,"source");val dst=file(capName(p));require(!dst.exists())
        val matches=children(u).filter{it.name==source && it.mime!=DocumentsContract.Document.MIME_TYPE_DIR};require(matches.size==1)
        val temp=File.createTempFile("import-",".part",staged())
        try{
            val digest=context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(u,matches[0].id))?.use{input->temp.outputStream().use{BridgeStreams.copy(input,it)}}?:throw IOException("No stream")
            RequestDeadline.checkTime()
            require(!dst.exists() && temp.renameTo(dst));return objectOf("name" to dst.name,"size" to dst.length(),"sha256" to digest)
        }finally{temp.delete()}
    }
    private fun exportTree(p:JsonObject):JsonObject {
        val u=tree();val f=file(capName(p));require(f.isFile)
        val n=capString(p,"destination");require(n.isNotBlank() && '/' !in n && n!="." && n!="..")
        require(children(u).none{it.name==n})
        val cr=context.contentResolver
        require(cr.persistedUriPermissions.any{it.uri==u && it.isWritePermission})
        val parent=DocumentsContract.buildDocumentUriUsingTree(u,DocumentsContract.getTreeDocumentId(u))
        RequestDeadline.checkTime()
        val target=DocumentsContract.createDocument(cr,parent,capString(p,"mime"),n)?:throw IOException("Create rejected")
        try{
            val sent=cr.openOutputStream(target,"w")?.use{out->f.inputStream().use{BridgeStreams.copy(it,out)}}?:throw IOException("Write unavailable")
            val actual=cr.openInputStream(target)?.use{BridgeStreams.copy(it)}?:throw IOException("Readback unavailable")
            check(actual==sent){"Export checksum mismatch"}
            return objectOf("name" to n,"sha256" to actual,"verified" to true)
        }catch(e:Exception){
            val removed=runCatching{DocumentsContract.deleteDocument(cr,target)}.getOrDefault(false)
            if(removed)throw e
            throw IOException("Export outcome uncertain; inspect selected folder",e)
        }
    }
    private fun network():JsonObject {
        val cm=context.getSystemService(ConnectivityManager::class.java);val net=cm.activeNetwork;val c=cm.getNetworkCapabilities(net)
        val transports=mutableListOf<String>()
        if(c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true)transports.add("WIFI")
        if(c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)==true)transports.add("CELLULAR")
        if(c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)==true)transports.add("ETHERNET")
        if(c?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true)transports.add("VPN")
        return objectOf("transports" to transports,"validated" to (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true),"metered" to cm.isActiveNetworkMetered,"generation" to NativeNetworkClock.epoch())
    }
    private fun device():JsonObject {
        val b=context.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val am=context.getSystemService(ActivityManager::class.java);val mem=ActivityManager.MemoryInfo();am.getMemoryInfo(mem)
        val pm=context.getSystemService(PowerManager::class.java);val kg=context.getSystemService(KeyguardManager::class.java)
        return objectOf("model" to Build.MODEL,"sdk" to Build.VERSION.SDK_INT,"battery_level" to b?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),"battery_scale" to b?.getIntExtra(BatteryManager.EXTRA_SCALE,100),"charging" to (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0),"interactive" to pm.isInteractive,"locked" to kg.isDeviceLocked,"idle" to pm.isDeviceIdleMode,"available_ram_bytes" to mem.availMem,"total_ram_bytes" to mem.totalMem,"private_storage_free_bytes" to context.filesDir.usableSpace,"network" to network())
    }
    private fun stream(p:JsonObject)=when(capString(p,"stream")){"music"->AudioManager.STREAM_MUSIC;"ring"->AudioManager.STREAM_RING;"alarm"->AudioManager.STREAM_ALARM;"notification"->AudioManager.STREAM_NOTIFICATION;else->throw IllegalArgumentException("stream")}
    private fun audio(p:JsonObject,write:Boolean):JsonObject {
        val a=context.getSystemService(AudioManager::class.java);val s=stream(p);val before=a.getStreamVolume(s);val min=a.getStreamMinVolume(s);val max=a.getStreamMaxVolume(s)
        if(write){val n=capLong(p,"volume");require(n in min.toLong()..max.toLong() && capLong(p,"expected_before")==before.toLong());a.setStreamVolume(s,n.toInt(),0)}
        val now=a.getStreamVolume(s);return objectOf("before" to before,"volume" to now,"min" to min,"max" to max,"verified" to (!write||now==capLong(p,"volume").toInt()))
    }
    private fun launch(intent:Intent):JsonObject {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved=intent.resolveActivity(context.packageManager)?:throw IllegalArgumentException("No resolvable activity")
        context.startActivity(intent)
        return objectOf("dispatch_ack" to true,"package" to resolved.packageName,"outcome_verified" to false)
    }
    private fun view(p:JsonObject):JsonObject {
        val u=Uri.parse(capString(p,"url"));val scheme=u.scheme?.lowercase().orEmpty()
        require(scheme.matches(Regex("[a-z][a-z0-9+.-]*")))
        if(scheme in setOf("http","https"))require(!u.host.isNullOrBlank())
        // Any scheme is dispatched; Android decides whether a handler exists and may open it.
        val intent=Intent(Intent.ACTION_VIEW,u)
        if(scheme=="http"||scheme=="https")intent.addCategory(Intent.CATEGORY_BROWSABLE)
        p.get("package")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isString}?.asString?.let{pkg->
            require(pkg.matches(Regex("[A-Za-z0-9_.]{3,160}")));intent.setPackage(pkg)}
        return launch(intent)
    }
    private fun settings(p:JsonObject):JsonObject {
        val action=when(capString(p,"page")){"wifi"->Settings.ACTION_WIFI_SETTINGS;"network"->Settings.ACTION_WIRELESS_SETTINGS;"bluetooth"->Settings.ACTION_BLUETOOTH_SETTINGS;"sound"->Settings.ACTION_SOUND_SETTINGS;"display"->Settings.ACTION_DISPLAY_SETTINGS;"battery"->Settings.ACTION_BATTERY_SAVER_SETTINGS;"notifications"->Settings.ACTION_APP_NOTIFICATION_SETTINGS
            // Any other value is taken as a literal intent action; Android resolves or refuses it.
            else->capString(p,"page").takeIf{it.length in 3..200 && '.' in it && it.all{c->c.isLetterOrDigit()||c=='.'||c=='_'}}?:throw IllegalArgumentException("page")}
        val intent=Intent(action)
        if(action==Settings.ACTION_APP_NOTIFICATION_SETTINGS){
            val pkg=capString(p,"package");require(pkg.matches(Regex("[A-Za-z0-9_.]{3,160}")))
            intent.putExtra(Settings.EXTRA_APP_PACKAGE,pkg)
        }
        return launch(intent)
    }
    private fun imageInfo(f:File):JsonObject {
        require(f.isFile);val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeFile(f.path,o);require(o.outWidth>0&&o.outHeight>0)
        return objectOf("name" to f.name,"width" to o.outWidth,"height" to o.outHeight,"mime" to o.outMimeType)
    }
    private fun nativeOcr(p:JsonObject):JsonObject {
        val f=file(capName(p));val i=imageInfo(f)
        val w=i.get("width").asInt;val h=i.get("height").asInt
        val max=p.get("max_edge")?.asInt?:3000
        require(max in 256..8192)
        var sample=1
        while(maxOf(w,h)/sample>max && sample<Int.MAX_VALUE/2)sample*=2
        val bitmap=BitmapFactory.decodeFile(f.path,BitmapFactory.Options().apply{inSampleSize=sample})?:throw IOException("Image decode failed")
        val recognizer=com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
        val started=SystemClock.elapsedRealtime()
        var pending:com.google.android.gms.tasks.Task<*>?=null
        try {
            RequestDeadline.checkTime()
            val task=recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bitmap,0))
            pending=task
            val result=com.google.android.gms.tasks.Tasks.await(task,RequestDeadline.remaining(25000),java.util.concurrent.TimeUnit.MILLISECONDS)
            val scaleX=w.toDouble()/bitmap.width;val scaleY=h.toDouble()/bitmap.height
            val words=result.textBlocks.flatMapIndexed{bi,block->block.lines.flatMapIndexed{li,line->line.elements.mapIndexed{wi,e->
                val b=e.boundingBox
                objectOf("text" to e.text,"bounds" to (b?.let{listOf(kotlin.math.round(it.left*scaleX).toInt(),kotlin.math.round(it.top*scaleY).toInt(),kotlin.math.round(it.right*scaleX).toInt(),kotlin.math.round(it.bottom*scaleY).toInt())}),"line" to listOf(bi,li),"position" to wi)
            }}}
            return objectOf("status" to "PASS","backend" to "mlkit_bundled_latin","text" to result.text,"words" to words,
                "source_width" to w,"source_height" to h,"decoded_width" to bitmap.width,"decoded_height" to bitmap.height,"elapsed_ms" to (SystemClock.elapsedRealtime()-started))
        } finally {
            val task=pending
            if(task!=null && !task.isComplete) {
                task.addOnCompleteListener { recognizer.close(); bitmap.recycle() }
            } else { recognizer.close(); bitmap.recycle() }
        }
    }
    private fun thumbnail(p:JsonObject):JsonObject {
        val f=file(capName(p));val dst=file(capName(p,"output"));require(!dst.exists())
        val i=imageInfo(f);val max=capLong(p,"max_edge");require(max in 1..4096)
        val w=i.get("width").asInt;val h=i.get("height").asInt;var sample=1
        while(maxOf(w,h)/sample>max*2 && sample<Int.MAX_VALUE/2)sample*=2
        val b=BitmapFactory.decodeFile(f.path,BitmapFactory.Options().apply{inSampleSize=sample})?:throw IOException("Decode failed")
        val temp=File.createTempFile("thumb-",".part",staged())
        try{
            val ratio=minOf(1.0,max.toDouble()/maxOf(b.width,b.height))
            val scaled=Bitmap.createScaledBitmap(b,maxOf(1,(b.width*ratio).toInt()),maxOf(1,(b.height*ratio).toInt()),true)
            try{temp.outputStream().use{require(scaled.compress(Bitmap.CompressFormat.PNG,100,it))}}finally{if(scaled!==b)scaled.recycle()}
            require(temp.renameTo(dst));return objectOf("file" to info(dst),"image" to imageInfo(dst))
        }finally{b.recycle();temp.delete()}
    }
    private fun media(p:JsonObject,control:Boolean):JsonObject {
        require(accessGranted(context))
        val sessions=context.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(context,PilotNotificationService::class.java))
        if(!control)return objectOf("sessions" to sessions.map{objectOf("package" to it.packageName,"state" to it.playbackState?.state,"actions" to it.playbackState?.actions)})
        val matches=sessions.filter{it.packageName==capString(p,"package")};require(matches.size==1)
        val c=matches[0];val state=c.playbackState?:throw IllegalArgumentException("No playback state")
        require(capLong(p,"expected_state")==state.state.toLong())
        val action=capString(p,"action")
        val flag=when(action){"play"->PlaybackState.ACTION_PLAY;"pause"->PlaybackState.ACTION_PAUSE;"next"->PlaybackState.ACTION_SKIP_TO_NEXT;"previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS;else->throw IllegalArgumentException("action")}
        require(state.actions and flag!=0L)
        when(action){"play"->c.transportControls.play();"pause"->c.transportControls.pause();"next"->c.transportControls.skipToNext();"previous"->c.transportControls.skipToPrevious()}
        return objectOf("dispatch_ack" to true,"outcome_verified" to false)
    }
    fun handle(r:CommandRequest):CommandResponse =
        RequestDeadline.run(r.expiresAtMs){ execute(r) }
    private fun execute(r:CommandRequest):CommandResponse {
        return try{
            val p=r.params?:throw IllegalArgumentException("params")
            val op=capString(p,"op");require(op in operations)
            val result=when(op){
                "catalog"->RuntimeHealth.catalog(context)
                "computing"->EmbeddedRdc.handle(context,p)
                "connectivity"->Connectivity.handle(context,p)
                "job_list"->NativeJobEngine.get(context).list(p)
                "device"->device()
                "network"->network()
                "audio_get","audio_set"->audio(p,op=="audio_set")
                "intent_view"->view(p)
                "intent_settings"->settings(p)
                "jobs"->jobs()
                "apk_cancel_session"->com.mobilemcp.pro.NativePackageInstall.cancel(context,capLong(p,"session_id").toInt())
                "apk_external_handlers"->{
                    val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p))
                    val uri=FileProvider.getUriForFile(context,context.packageName+".bridge",f)
                    val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    objectOf("handlers" to context.packageManager.queryIntentActivities(intent,0).map{
                        objectOf("package" to it.activityInfo.packageName,"activity" to it.activityInfo.name)
                    })
                }
                "apk_install_shizuku","apk_install_embedded","apk_install_adb"->synchronized(fileLock){
                    val parts=p.getAsJsonArray("files").map{item->val q=item.asJsonObject;val f=file(capName(q));require(f.isFile && hash(f)==capDigest(q));f}
                    if(op=="apk_install_adb")AdbPackageInstaller.install(context,parts,capString(p,"package")) else EmbeddedInstaller.install(context,parts,capString(p,"package"))
                }
                "apk_fixture_inspect"->synchronized(fileLock){EmbeddedSplitFixture.inspect(context)}
                "embedded_shell_status"->EmbeddedShell.status()
                "embedded_shell_probe"->EmbeddedShell.probe(context)
                "adb_probe"->WirelessAdb.probe(context)
                "adb_status"->WirelessAdb.status(context)
                "adb_connect"->{
                    val ep=p.get("endpoint")?.asString?.let{WirelessAdb.parseEndpoint(it)}
                    WirelessAdb.connect(context,ep?.second ?: p.get("port")?.asInt,ep?.first ?: "127.0.0.1")
                }
                "adb_disconnect"->WirelessAdb.disconnect(context)
                "apk_installer_connection"->InstallerConnection.status(context)
                "apk_sessions"->com.mobilemcp.pro.NativePackageInstall.sessions(context)
                "apk_open_confirmation"->com.mobilemcp.pro.NativePackageInstall.openConfirmation(context,capLong(p,"session_id").toInt())
                "apk_import_sources"->synchronized(fileLock){val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p));lifecycle.importSources(JsonParser.parseString(f.readText()))}
                "apk_export_sources"->lifecycle.exportSources()
                "apk_install_archive"->synchronized(fileLock){val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p));lifecycle.installArchive(p,f,root())}
                "apk_reconcile"->synchronized(fileLock){lifecycle.reconcile(p,root())}
                "apk_reconcile_all"->synchronized(fileLock){lifecycle.reconcileAll(root())}
                "apk_update"->synchronized(fileLock){lifecycle.reconcile(p,root(),true)}
                "apk_external_install"->synchronized(fileLock){
                    val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p))
                    val uri=FileProvider.getUriForFile(context,context.packageName+".bridge",f)
                    val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    p.get("installer_package")?.asString?.let{intent.setPackage(it)}
                    context.startActivity(intent)
                    objectOf("dispatch_ack" to true,"outcome_verified" to false)
                }
                "apk_schedule"->LifecycleSchedule.schedule(context,p)
                "apk_schedule_status"->LifecycleSchedule.status(context)
                "apk_schedule_cancel"->LifecycleSchedule.cancel(context)
                "apk_select"->lifecycle.select(p)
                "apk_prepare"->synchronized(fileLock){lifecycle.prepare(p,root())}
                "apk_unpack"->synchronized(fileLock){val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p));lifecycle.unpack(p,f,root())}
                "apk_source_search"->lifecycle.searchSources(p)
                "apk_community_config"->lifecycle.communityConfig(p)
                "apk_update_health"->lifecycle.updateHealth(p)
                "apk_check"->lifecycle.check(p)
                "apk_check_all"->lifecycle.checkAll()
                "apk_install_set"->synchronized(fileLock){
                    val parts=p.getAsJsonArray("files").map { item -> val q=item.asJsonObject; val f=file(capName(q)); require(f.isFile && hash(f)==capDigest(q)); f }
                    com.mobilemcp.pro.NativePackageInstall.installSet(context,parts,capString(p,"package"),p.get("user_action")?.asBoolean==true)
                }
                "apk_release"->lifecycle.release(p)
                "apk_download"->synchronized(fileLock){lifecycle.download(p,file(capName(p)))}
                "apk_inspect"->lifecycle.inspect(file(capName(p)))
                "apk_track"->lifecycle.track(p)
                "apk_tracked"->lifecycle.tracked()
                "apk_untrack"->lifecycle.untrack(p)
                "apk_install_info"->com.mobilemcp.pro.NativePackageInstall.info(context)
                "apk_status"->com.mobilemcp.pro.NativePackageInstall.status(context,capLong(p,"session_id").toInt())
                "apk_install"->synchronized(fileLock){
                    val f=file(capName(p));require(f.isFile && hash(f)==capDigest(p))
                    com.mobilemcp.pro.NativePackageInstall.install(context,f,capString(p,"package"),p.get("user_action")?.asBoolean==true)
                }
                "notifications"->PilotNotificationService.instance?.snapshot(p)?:throw SecurityException("Notification access not connected")
                "notification_reply"->PilotNotificationService.instance?.reply(p)?:throw SecurityException("Notification access not connected")
                "media_list","media_control"->media(p,op=="media_control")
                else->synchronized(fileLock){
                    when(op){
                        "file_begin"->writeBegin(p)
                        "file_chunk"->chunk(p)
                        "file_finish"->finish(p)
                        "file_info"->info(file(capName(p)))
                        "file_read"->readFile(p)
                        "file_list"->objectOf("files" to root().listFiles().orEmpty().filter{it.isFile}.sortedBy{it.name}.map{objectOf("name" to it.name,"size" to it.length())})
                        "file_remove"->removeFile(p)
                        "file_share"->{val f=file(capName(p));require(f.isFile&&hash(f)==capDigest(p));val uri=FileProvider.getUriForFile(context,context.packageName+".bridge",f)
                            launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(capString(p,"mime")).putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share file"))}
                        "tree_list"->objectOf("children" to children(tree()).map{objectOf("name" to it.name,"mime" to it.mime,"size" to it.size)})
                        "tree_import"->importTree(p)
                        "tree_export"->exportTree(p)
                        "image_info"->imageInfo(file(capName(p)))
                        "image_ocr"->nativeOcr(p)
                        "image_thumbnail"->thumbnail(p)
                        else->throw IllegalArgumentException("op")
                    }
                }
            }
            val state=result.get("install_state")?.asString
            val status=installExecutionStatus(state,result.get("outcome_verified")?.takeUnless{it.isJsonNull}?.asBoolean)
            if(status==com.mobilemcp.pro.model.ExecutionStatus.FAILED) CommandResponse(r.id,false,result,result.get("message")?.asString,status)
            else CommandResponse.success(r.id,result,status)
        }catch(e:java.util.concurrent.TimeoutException){CommandResponse.error(r.id,"Request expired during execution")}
        catch(e:SecurityException){CommandResponse.error(r.id,"Required Android permission or selected scope unavailable")}
        catch(e:IllegalArgumentException){CommandResponse.error(r.id,"Invalid capability arguments or current state mismatch")}
        catch(e:Exception){CommandResponse.error(r.id,"Capability failed or outcome uncertain; inspect state")}
    }
}

