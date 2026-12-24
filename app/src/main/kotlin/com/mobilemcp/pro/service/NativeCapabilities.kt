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

/** What a transfer said about itself when it began. */
internal fun transferNote(f:File):JsonObject {
    needState(f.isFile,"transfer_id","Transfer not started")
    return JsonParser.parseString(f.readText()).asJsonObject
}
/** How a stored picture has to be turned to stand upright: mirrored first, then turned clockwise. */
internal data class Turn(val degrees:Int,val mirrored:Boolean) {
    fun size(width:Int,height:Int)=if(degrees%180==0)width to height else height to width
}
/** From the orientation number a camera writes into a photo (EXIF 1 to 8). */
internal fun turned(orientation:Int)=when(orientation) {
    2->Turn(0,true);3->Turn(180,false);4->Turn(180,true);5->Turn(270,true)
    6->Turn(90,false);7->Turn(90,true);8->Turn(270,false);else->Turn(0,false)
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
    private fun file(n:String):File=File(root(),n).also{needArgument(capValidFilename(n) && it.canonicalFile.parentFile==root().canonicalFile,"name")}
    private fun stage(id:String)=File(staged(),id+".part").also{require(capTransferPattern.matches(id))}
    private fun meta(id:String)=File(staged(),id+".json").also{require(capTransferPattern.matches(id))}
    private fun hash(f:File)=BridgeStreams.hash(f)
    private fun stored(p:JsonObject,k:String="name"):File=file(capName(p,k)).also{needState(it.isFile,k,"File not found: "+it.name)}
    /** A stored file that is still the one the caller described. */
    private fun verified(p:JsonObject):File=stored(p).also{needState(hash(it)==capDigest(p),"sha256","File content differs: "+it.name)}
    private fun info(f:File):JsonObject { needState(f.isFile,"name","File not found: "+f.name);return objectOf("name" to f.name,"size" to f.length(),"sha256" to hash(f)) }
    private fun metaRead(id:String)=transferNote(meta(id))
    private fun writeBegin(p:JsonObject):JsonObject {
        val id=capTransferId(p);val n=capName(p);val size=capLong(p,"size");val hash=capDigest(p)
        needArgument(size>=0,"size")
        val m=objectOf("name" to n,"size" to size,"sha256" to hash)
        val f=file(n)
        // A partial transfer cannot be rebound to an unrelated completed object.
        val pending=meta(id).exists()
        if(pending) needState(metaRead(id)==m,"transfer_id","This transfer belongs to another file")
        if(f.exists()){val i=info(f);needState(i.get("size").asLong==size && i.get("sha256").asString==hash,"name","Another file has this name");return objectOf("state" to "DONE","offset" to size)}
        if(!pending){
            needState(!stage(id).exists(),"transfer_id","This transfer has data but no description")
            val journal=android.util.AtomicFile(meta(id))
            val out=journal.startWrite()
            try { out.write(gson.toJson(m).toByteArray()); journal.finishWrite(out) }
            catch(e:Exception){journal.failWrite(out);throw e}
        }
        if(!stage(id).exists())check(stage(id).createNewFile())
        return objectOf("state" to "READY","offset" to stage(id).length())
    }
    private fun chunk(p:JsonObject):JsonObject {
        val id=capTransferId(p);needState(stage(id).isFile,"transfer_id","Transfer not started")
        val m=metaRead(id);val f=stage(id)
        val offset=capLong(p,"offset");val data=Base64.decode(capString(p,"data_b64"),Base64.NO_WRAP)
        needArgument(data.isNotEmpty() && data.size<=32768,"data_b64")
        needArgument(offset>=0 && offset<=m.get("size").asLong-data.size,"offset")
        RandomAccessFile(f,"rw").use{out->
            if(offset<out.length()){
                needState(offset+data.size<=out.length(),"offset","This part overlaps the end of what was received")
                out.seek(offset);val old=ByteArray(data.size);out.readFully(old);needState(MessageDigest.isEqual(old,data),"data_b64","This part differs from what was received")
            }else{needState(offset==out.length(),"offset","Parts are missing before this one");out.seek(offset);out.write(data);out.fd.sync()}
            return objectOf("offset" to out.length(),"accepted" to true)
        }
    }
    private fun finish(p:JsonObject):JsonObject {
        val id=capTransferId(p);val m=metaRead(id);val f=stage(id);val dst=file(m.get("name").asString)
        if(dst.exists()){
            val receipt=info(dst)
            needState(receipt==m,"transfer_id","Another file has this name")
            if(f.exists())check(f.delete())
            return receipt
        }
        needState(f.isFile && f.length()==m.get("size").asLong && hash(f)==m.get("sha256").asString,"transfer_id","The received data is incomplete or differs")
        RequestDeadline.checkTime()
        check(f.renameTo(dst))
        return m
    }
    private fun removeFile(p:JsonObject):JsonObject {
        val f=stored(p)
        // The digest stays an optional compare-and-delete: when given it must match the file.
        if(p.has("sha256"))needState(hash(f)==capDigest(p),"sha256","File content differs: "+f.name)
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
        val f=stored(p)
        val off=capLong(p,"offset");val len=capLong(p,"length");needArgument(off>=0 && off<=f.length(),"offset");needArgument(len in 1..32768,"length")
        RandomAccessFile(f,"r").use{r->r.seek(off);val b=ByteArray(minOf(len,f.length()-off).toInt());r.readFully(b)
            return objectOf("offset" to off,"length" to b.size,"next" to off+b.size,"eof" to (off+b.size==f.length()),"data_b64" to Base64.encodeToString(b,Base64.NO_WRAP))}
    }
    private fun tree():Uri=treeUri(context)?:throw PermissionNeeded("shared_folder")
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
    /** The shared folder, when the owner also allowed changes in it. */
    private fun treeForWriting():Uri=tree().also{u->
        if(context.contentResolver.persistedUriPermissions.none{it.uri==u && it.isWritePermission})throw PermissionNeeded("shared_folder")
    }
    private fun nameOf(u:Uri):String?=context.contentResolver.query(u,arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)
        ?.use{if(it.moveToFirst())it.getString(0) else null}
    private fun removeTree(p:JsonObject):JsonObject {
        val u=treeForWriting();val n=capString(p,"name")
        val matches=children(u).filter{it.name==n && it.mime!=DocumentsContract.Document.MIME_TYPE_DIR};needState(matches.size==1,"name","File not found in the shared folder")
        RequestDeadline.checkTime()
        val removed=DocumentsContract.deleteDocument(context.contentResolver,DocumentsContract.buildDocumentUriUsingTree(u,matches[0].id))
        return objectOf("removed" to removed,"verified" to children(u).none{it.id==matches[0].id})
    }
    private fun importTree(p:JsonObject):JsonObject {
        val u=tree();val source=capString(p,"source");val dst=file(capName(p));needState(!dst.exists(),"name","A file already has this name")
        val matches=children(u).filter{it.name==source && it.mime!=DocumentsContract.Document.MIME_TYPE_DIR};needState(matches.size==1,"source","File not found in the shared folder")
        val temp=File.createTempFile("import-",".part",staged())
        try{
            val digest=context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(u,matches[0].id))?.use{input->temp.outputStream().use{BridgeStreams.copy(input,it)}}?:throw IOException("No stream")
            RequestDeadline.checkTime()
            needState(!dst.exists() && temp.renameTo(dst),"name","A file already has this name");return objectOf("name" to dst.name,"size" to dst.length(),"sha256" to digest)
        }finally{temp.delete()}
    }
    private fun exportTree(p:JsonObject):JsonObject {
        val f=stored(p);val u=treeForWriting()
        val n=capString(p,"destination");needArgument(n.isNotBlank() && '/' !in n && n!="." && n!="..","destination")
        needState(children(u).none{it.name==n},"destination","A file already has this name")
        val cr=context.contentResolver
        val parent=DocumentsContract.buildDocumentUriUsingTree(u,DocumentsContract.getTreeDocumentId(u))
        RequestDeadline.checkTime()
        val target=DocumentsContract.createDocument(cr,parent,capString(p,"mime"),n)?:throw IOException("Create rejected")
        try{
            val sent=cr.openOutputStream(target,"w")?.use{out->f.inputStream().use{BridgeStreams.copy(it,out)}}?:throw IOException("Write unavailable")
            val actual=cr.openInputStream(target)?.use{BridgeStreams.copy(it)}?:throw IOException("Readback unavailable")
            check(actual==sent){"Export checksum mismatch"}
            // Android adds an extension when the name has none that fits the type.
            return objectOf("name" to (nameOf(target)?:n),"sha256" to actual,"verified" to true)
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
    private fun stream(p:JsonObject)=when(capString(p,"stream")){"music"->AudioManager.STREAM_MUSIC;"ring"->AudioManager.STREAM_RING;"alarm"->AudioManager.STREAM_ALARM;"notification"->AudioManager.STREAM_NOTIFICATION;else->throw InvalidArgument("stream")}
    private fun audio(p:JsonObject,write:Boolean):JsonObject {
        val a=context.getSystemService(AudioManager::class.java);val s=stream(p);val before=a.getStreamVolume(s);val min=a.getStreamMinVolume(s);val max=a.getStreamMaxVolume(s)
        if(write){val n=capLong(p,"volume");needArgument(n in min.toLong()..max.toLong(),"volume");needState(capLong(p,"expected_before")==before.toLong(),"expected_before","The volume is now $before");a.setStreamVolume(s,n.toInt(),0)}
        val now=a.getStreamVolume(s);return objectOf("before" to before,"volume" to now,"min" to min,"max" to max,"verified" to (!write||now==capLong(p,"volume").toInt()))
    }
    private fun launch(intent:Intent,display:Int?=null):JsonObject {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved=intent.resolveActivity(context.packageManager)?:throw StateMismatch("activity","No app can open this")
        if(display==null)context.startActivity(intent) else context.startActivity(intent,context.launchOptions(display,intent))
        return objectOf("dispatch_ack" to true,"package" to resolved.packageName,"outcome_verified" to false,"display_id" to (display?:0))
    }
    private fun view(p:JsonObject):JsonObject {
        val u=Uri.parse(capString(p,"url"));val scheme=u.scheme?.lowercase().orEmpty()
        needArgument(scheme.matches(Regex("[a-z][a-z0-9+.-]*")),"url")
        if(scheme in setOf("http","https"))needArgument(!u.host.isNullOrBlank(),"url")
        // Any scheme is dispatched; Android decides whether a handler exists and may open it.
        val intent=Intent(Intent.ACTION_VIEW,u)
        if(scheme=="http"||scheme=="https")intent.addCategory(Intent.CATEGORY_BROWSABLE)
        p.get("package")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isString}?.asString?.let{pkg->
            needArgument(pkg.matches(Regex("[A-Za-z0-9_.]{3,160}")),"package");intent.setPackage(pkg)}
        return launch(intent,p.get("display_id")?.asInt)
    }
    private fun settings(p:JsonObject):JsonObject {
        val action=when(capString(p,"page")){"wifi"->Settings.ACTION_WIFI_SETTINGS;"network"->Settings.ACTION_WIRELESS_SETTINGS;"bluetooth"->Settings.ACTION_BLUETOOTH_SETTINGS;"sound"->Settings.ACTION_SOUND_SETTINGS;"display"->Settings.ACTION_DISPLAY_SETTINGS;"battery"->Settings.ACTION_BATTERY_SAVER_SETTINGS;"notifications"->Settings.ACTION_APP_NOTIFICATION_SETTINGS
            // Any other value is taken as a literal intent action; Android resolves or refuses it.
            else->capString(p,"page").takeIf{it.length in 3..200 && '.' in it && it.all{c->c.isLetterOrDigit()||c=='.'||c=='_'}}?:throw InvalidArgument("page")}
        val intent=Intent(action)
        if(action==Settings.ACTION_APP_NOTIFICATION_SETTINGS){
            val pkg=capString(p,"package");needArgument(pkg.matches(Regex("[A-Za-z0-9_.]{3,160}")),"package")
            intent.putExtra(Settings.EXTRA_APP_PACKAGE,pkg)
        }
        return launch(intent,p.get("display_id")?.asInt)
    }
    private fun imageInfo(f:File):JsonObject {
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeFile(f.path,o);needState(o.outWidth>0&&o.outHeight>0,"name","Not an image: "+f.name)
        val (width,height)=turn(f,o.outMimeType).size(o.outWidth,o.outHeight)
        return objectOf("name" to f.name,"width" to width,"height" to height,"mime" to o.outMimeType)
    }
    /** Android decodes a JPEG as the sensor saw it and leaves the camera's note on how it was held to the app. */
    private fun turn(f:File,mime:String?)=turned(if(mime!="image/jpeg")0 else
        runCatching{android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,0)}.getOrDefault(0))
    private fun upright(f:File,mime:String?,sample:Int):Bitmap {
        val raw=BitmapFactory.decodeFile(f.path,BitmapFactory.Options().apply{inSampleSize=sample})?:throw IOException("Image decode failed")
        val t=turn(f,mime)
        if(t==Turn(0,false))return raw
        val m=android.graphics.Matrix().apply{if(t.mirrored)postScale(-1f,1f);postRotate(t.degrees.toFloat())}
        return try{Bitmap.createBitmap(raw,0,0,raw.width,raw.height,m,true)}finally{raw.recycle()}
    }
    private fun nativeOcr(p:JsonObject):JsonObject {
        val max=p.get("max_edge")?.asInt?:3000
        needArgument(max in 256..8192,"max_edge")
        return readPicture(stored(p),max)
    }
    /** The words in a picture from the gallery or another app. Nothing of the picture stays here. */
    fun wordsIn(picture:Uri):String {
        val f=File.createTempFile("picture-",".part",staged())
        try {
            context.contentResolver.openInputStream(picture)?.use{input->f.outputStream().use{BridgeStreams.copy(input,it)}}?:throw IOException("No stream")
            return readPicture(f,3000).get("text").asString
        } finally { f.delete() }
    }
    /** Takes a file the owner picked into the app under [name], or the next free name like it. */
    fun take(source:Uri,name:String):File {
        val temp=File.createTempFile("import-",".part",staged())
        try {
            context.contentResolver.openInputStream(source)?.use{input->temp.outputStream().use{BridgeStreams.copy(input,it)}}?:throw IOException("No stream")
            val dst=file(com.mobilemcp.pro.home.freeName(name,root().list().orEmpty().toSet()))
            needState(temp.renameTo(dst),"name","A file already has this name")
            return dst
        } finally { temp.delete() }
    }
    /** Where the app keeps a file of its own, for a copy to or from Debian. */
    fun place(name:String):File=file(name)
    private fun readPicture(f:File,max:Int):JsonObject {
        val i=imageInfo(f)
        val w=i.get("width").asInt;val h=i.get("height").asInt
        var sample=1
        while(maxOf(w,h)/sample>max && sample<Int.MAX_VALUE/2)sample*=2
        val bitmap=upright(f,i.get("mime").asString,sample)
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
        val f=stored(p);val dst=file(capName(p,"output"));needState(!dst.exists(),"output","A file already has this name")
        val i=imageInfo(f);val max=capLong(p,"max_edge");needArgument(max in 1..4096,"max_edge")
        val w=i.get("width").asInt;val h=i.get("height").asInt;var sample=1
        while(maxOf(w,h)/sample>max*2 && sample<Int.MAX_VALUE/2)sample*=2
        val b=upright(f,i.get("mime").asString,sample)
        val temp=File.createTempFile("thumb-",".part",staged())
        try{
            val ratio=minOf(1.0,max.toDouble()/maxOf(b.width,b.height))
            val scaled=Bitmap.createScaledBitmap(b,maxOf(1,(b.width*ratio).toInt()),maxOf(1,(b.height*ratio).toInt()),true)
            try{temp.outputStream().use{require(scaled.compress(Bitmap.CompressFormat.PNG,100,it))}}finally{if(scaled!==b)scaled.recycle()}
            needState(temp.renameTo(dst),"output","A file already has this name");return objectOf("file" to info(dst),"image" to imageInfo(dst))
        }finally{b.recycle();temp.delete()}
    }
    private fun media(p:JsonObject,control:Boolean):JsonObject {
        if(!accessGranted(context))throw PermissionNeeded("notification_access")
        val sessions=context.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(context,PilotNotificationService::class.java))
        fun said(c:android.media.session.MediaController,key:String)=c.metadata?.getText(key)?.toString()?.takeIf{it.isNotBlank()}
        if(!control)return objectOf("sessions" to sessions.map{objectOf("package" to it.packageName,"state" to it.playbackState?.state,"actions" to it.playbackState?.actions,
            "title" to (said(it,android.media.MediaMetadata.METADATA_KEY_TITLE)?:said(it,android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)),
            "artist" to (said(it,android.media.MediaMetadata.METADATA_KEY_ARTIST)?:said(it,android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)))})
        val matches=sessions.filter{it.packageName==capString(p,"package")};needState(matches.size==1,"package","This app has no single media session")
        val c=matches[0];val state=c.playbackState?:throw StateMismatch("package","This app reports no playback state")
        needState(capLong(p,"expected_state")==state.state.toLong(),"expected_state","The playback state is now "+state.state)
        val action=capString(p,"action")
        val flag=when(action){"play"->PlaybackState.ACTION_PLAY;"pause"->PlaybackState.ACTION_PAUSE;"next"->PlaybackState.ACTION_SKIP_TO_NEXT;"previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS;else->throw InvalidArgument("action")}
        needState(state.actions and flag!=0L,"action","The player does not offer this now")
        when(action){"play"->c.transportControls.play();"pause"->c.transportControls.pause();"next"->c.transportControls.skipToNext();"previous"->c.transportControls.skipToPrevious()}
        return objectOf("dispatch_ack" to true,"outcome_verified" to false)
    }
    fun handle(r:CommandRequest):CommandResponse =
        RequestDeadline.run(r.expiresAtMs){ execute(r) }
    private fun execute(r:CommandRequest):CommandResponse {
        var op=""
        return try{
            val p=r.params?:throw InvalidArgument("params")
            op=capString(p,"op");if(op !in CommandCatalog.capabilities)throw Refusal(FailureCode.UNKNOWN_COMMAND,"op","Unknown operation: $op")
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
                    val f=verified(p)
                    val uri=FileProvider.getUriForFile(context,context.packageName+".bridge",f)
                    val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    objectOf("handlers" to context.packageManager.queryIntentActivities(intent,0).map{
                        objectOf("package" to it.activityInfo.packageName,"activity" to it.activityInfo.name)
                    })
                }
                "apk_install_shizuku","apk_install_embedded","apk_install_adb"->synchronized(fileLock){
                    val parts=capFiles(p).map(::verified)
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
                "apk_import_sources"->synchronized(fileLock){val f=verified(p);lifecycle.importSources(JsonParser.parseString(f.readText()))}
                "apk_export_sources"->lifecycle.exportSources()
                "apk_install_archive"->synchronized(fileLock){val f=verified(p);lifecycle.installArchive(p,f,root())}
                "apk_reconcile"->synchronized(fileLock){lifecycle.reconcile(p,root())}
                "apk_reconcile_all"->synchronized(fileLock){lifecycle.reconcileAll(root())}
                "apk_update"->synchronized(fileLock){lifecycle.reconcile(p,root(),true)}
                "apk_external_install"->synchronized(fileLock){
                    val f=verified(p)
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
                "apk_unpack"->synchronized(fileLock){val f=verified(p);lifecycle.unpack(p,f,root())}
                "apk_source_search"->lifecycle.searchSources(p)
                "apk_community_config"->lifecycle.communityConfig(p)
                "apk_update_health"->lifecycle.updateHealth(p)
                "apk_check"->lifecycle.check(p)
                "apk_check_all"->lifecycle.checkAll()
                "apk_install_set"->synchronized(fileLock){
                    val parts=capFiles(p).map(::verified)
                    com.mobilemcp.pro.NativePackageInstall.installSet(context,parts,capString(p,"package"),p.get("user_action")?.asBoolean==true)
                }
                "apk_release"->lifecycle.release(p)
                "apk_versions"->lifecycle.versions(p)
                "apk_download"->synchronized(fileLock){lifecycle.download(p,file(capName(p)))}
                "apk_inspect"->stored(p).let{if(isPackageFile(it.name) && !it.name.endsWith(".apk",true))lifecycle.inspectArchive(it) else lifecycle.inspect(it)}
                "apk_track"->lifecycle.track(p)
                "apk_tracked"->lifecycle.tracked()
                "apk_untrack"->lifecycle.untrack(p)
                "apk_install_info"->com.mobilemcp.pro.NativePackageInstall.info(context)
                "apk_status"->com.mobilemcp.pro.NativePackageInstall.status(context,capLong(p,"session_id").toInt())
                "apk_install"->synchronized(fileLock){
                    val f=verified(p)
                    com.mobilemcp.pro.NativePackageInstall.install(context,f,capString(p,"package"),p.get("user_action")?.asBoolean==true)
                }
                "notifications"->PilotNotificationService.instance?.snapshot(p)?:throw PermissionNeeded("notification_access")
                "notification_reply"->PilotNotificationService.instance?.reply(p)?:throw PermissionNeeded("notification_access")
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
                        "file_share"->{val f=verified(p);val uri=FileProvider.getUriForFile(context,context.packageName+".bridge",f)
                            launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(capString(p,"mime")).putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share file"))}
                        "tree_list"->objectOf("children" to children(tree()).map{objectOf("name" to it.name,"mime" to it.mime,"size" to it.size)})
                        "tree_import"->importTree(p)
                        "tree_export"->exportTree(p)
                        "tree_remove"->removeTree(p)
                        "image_info"->imageInfo(stored(p))
                        "image_ocr"->nativeOcr(p)
                        "image_thumbnail"->thumbnail(p)
                        else->throw Refusal(FailureCode.UNKNOWN_COMMAND,"op","Unknown operation: $op")
                    }
                }
            }
            capabilityResponse(r.id,op,p,result)
        }catch(e:Exception){capabilityFailure(r.id,op,e)}
    }
}

