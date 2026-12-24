package com.mobilemcp.pro.service

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.*
import com.google.gson.JsonObject
import com.mobilemcp.pro.shell.EmbeddedShellMain
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Own-app Binder rendezvous. The owner and shell retain their Android-assigned UIDs. */
class EmbeddedShellProvider:ContentProvider() {
    override fun onCreate()=true
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
        if(Binder.getCallingUid()!=2000)throw SecurityException("Shell identity required")
        require(method=="attach")
        return EmbeddedShell.attach(extras?.getString("nonce"),extras?.getBinder("server"))
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
    override fun getType(uri:Uri):String?=null
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
}

internal object EmbeddedShell {
    private val startLock=Any()
    private val owner=Binder()
    @Volatile private var remote:IBinder?=null
    @Volatile private var nonce:String?=null
    @Volatile private var ready:CountDownLatch?=null
    @Volatile private var lastError:String?=null
    @Synchronized fun attach(token:String?,server:IBinder?):Bundle {
        if(token==null || token!=nonce || server==null)throw SecurityException("Unexpected Binder rendezvous")
        nonce=null
        remote=server
        server.linkToDeath({if(remote===server)remote=null},0)
        ready?.countDown()
        return Bundle().apply{putBinder("owner",owner)}
    }
    fun status()=JsonObject().apply {
        addProperty("backend","embedded_shell_binder")
        addProperty("connected",remote?.isBinderAlive==true)
        addProperty("last_error",lastError)
    }
    private fun transaction(b:IBinder,code:Int,name:String?=null,argv:Array<String>?=null,mergeError:Boolean=true,rows:Int=0,cols:Int=0,descriptor:String=EmbeddedShellMain.DESCRIPTOR):Bundle {
        val data=Parcel.obtain();val reply=Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            if(name!=null)data.writeString(name)
            if(argv!=null){data.writeStringArray(argv);data.writeInt(if(mergeError)1 else 0);data.writeInt(rows);data.writeInt(cols)}
            check(b.transact(code,data,reply,0)){"Binder transaction unavailable"}
            reply.readException()
            return reply.readBundle(EmbeddedShell::class.java.classLoader)?:error("Empty Binder reply")
        }finally{data.recycle();reply.recycle()}
    }
    fun start(c:Context):JsonObject=synchronized(startLock) {
        if(ConnectionForegroundService.policy(c).manuallyStopped) {
            lastError="POCO disconnected"
            return@synchronized status()
        }
        if(remote?.isBinderAlive!=true) {
            val token=UUID.randomUUID().toString()
            val latch=CountDownLatch(1)
            nonce=token;ready=latch
            try {
                val apk=c.applicationInfo.sourceDir
                val authority=c.packageName+".embedded_shell"
                WirelessAdb.withConnection(c){m->
                    val command="CLASSPATH='$apk' nohup /system/bin/app_process /system/bin --nice-name=poco_embedded_shell com.mobilemcp.pro.shell.EmbeddedShellMain ${Process.myUid()} '$token' '$authority' '$apk' >/dev/null 2>&1 </dev/null &"
                    AdbShell.run(m,command)
                }
                check(latch.await(RequestDeadline.remaining(15000),TimeUnit.MILLISECONDS)){"Binder rendezvous not received"}
                lastError=null
            }catch(e:Exception){lastError=e.message?:e.javaClass.simpleName}
            finally{nonce=null;ready=null}
        }
        status()
    }
    fun stop() = synchronized(startLock) {
        val b = remote
        remote = null
        if (b?.isBinderAlive == true) runCatching { transaction(b, IBinder.FIRST_CALL_TRANSACTION+4) }
        Unit
    }
    internal class RemoteProcess(private val handle:IBinder, val stdout:ParcelFileDescriptor, val stdin:ParcelFileDescriptor,val stderr:ParcelFileDescriptor?=null):java.io.Closeable {
        private fun call(code:Int)=transaction(handle,code,descriptor=EmbeddedShellMain.CHILD_DESCRIPTOR)
        fun status()=call(IBinder.FIRST_CALL_TRANSACTION)
        fun waitFor()=call(IBinder.FIRST_CALL_TRANSACTION+1).getInt("exit_code")
        fun terminate()=call(IBinder.FIRST_CALL_TRANSACTION+2)
        override fun close(){try{stdin.close()}finally{try{stdout.close()}finally{stderr?.close()}}}
    }
    @Suppress("DEPRECATION")
    internal fun spawn(c:Context,argv:List<String>,mergeError:Boolean=true,rows:Int=0,cols:Int=0):RemoteProcess {
        check(!ConnectionForegroundService.policy(c).manuallyStopped) { "POCO disconnected" }
        start(c)
        check(!ConnectionForegroundService.policy(c).manuallyStopped) { "POCO disconnected" }
        val b=remote?:error(lastError?:"Embedded shell unavailable")
        val r=transaction(b,IBinder.FIRST_CALL_TRANSACTION+3,argv=argv.toTypedArray(),mergeError=mergeError,rows=rows,cols=cols)
        return RemoteProcess(r.getBinder("process")?:error("Missing process handle"),
            r.getParcelable<ParcelFileDescriptor>("stdout")?:error("Missing stdout"),
            r.getParcelable<ParcelFileDescriptor>("stdin")?:error("Missing stdin"),r.getParcelable<ParcelFileDescriptor>("stderr"))
    }
    fun probe(c:Context):JsonObject {
        start(c)
        val b=remote?:return status()
        return try{
            val identity=transaction(b,IBinder.FIRST_CALL_TRANSACTION)
            val service=transaction(b,IBinder.FIRST_CALL_TRANSACTION+1,"package")
            val pkg=transaction(b,IBinder.FIRST_CALL_TRANSACTION+2,c.packageName)
            val child=spawn(c,listOf("/system/bin/id")).use { process ->
                process.stdin.close()
                val output=ParcelFileDescriptor.AutoCloseInputStream(process.stdout).bufferedReader().use{it.readText()}.trim()
                Bundle().apply{putInt("exit_code",process.waitFor());putString("stdout",output)}
            }
            val echo=spawn(c,listOf("/system/bin/cat")).use { process ->
                val expected="POCO Binder stdin UTF-8 kiểm thử"
                ParcelFileDescriptor.AutoCloseOutputStream(process.stdin).use{it.write(expected.toByteArray(Charsets.UTF_8))}
                val observed=ParcelFileDescriptor.AutoCloseInputStream(process.stdout).bufferedReader().use{it.readText()}
                process.waitFor()==0 && observed==expected
            }
            val lifecycle=spawn(c,listOf("/system/bin/sleep","30")).use { process ->
                val alive=process.status().getBoolean("alive")
                process.terminate()
                val exit=process.waitFor()
                Bundle().apply{putBoolean("initial_alive",alive);putBoolean("terminated",!process.status().getBoolean("alive"));putInt("exit_code",exit)}
            }
            status().apply{
                addProperty("server_uid",identity.getInt("uid"));addProperty("server_pid",identity.getInt("pid"))
                addProperty("protocol",identity.getInt("protocol"))
                addProperty("system_service",service.getString("name"))
                addProperty("system_service_descriptor",service.getString("descriptor"))
                addProperty("system_service_alive",service.getBoolean("alive"))
                addProperty("binder_package",pkg.getString("package"))
                addProperty("binder_version_code",pkg.getLong("version_code"))
                addProperty("binder_version_name",pkg.getString("version_name"))
                addProperty("process_initial_alive",lifecycle.getBoolean("initial_alive"))
                addProperty("process_terminated",lifecycle.getBoolean("terminated"))
                addProperty("terminated_exit_code",lifecycle.getInt("exit_code"))
                addProperty("stdin_roundtrip_verified",echo)
                addProperty("child_exit_code",child.getInt("exit_code"));addProperty("child_identity",child.getString("stdout"))
                addProperty("outcome_verified",identity.getInt("uid")==2000 && service.getBoolean("alive") && pkg.getBoolean("found") && pkg.getString("package")==c.packageName && pkg.getLong("version_code")==c.packageManager.getPackageInfo(c.packageName,0).longVersionCode && echo && lifecycle.getBoolean("initial_alive") && lifecycle.getBoolean("terminated") && child.getInt("exit_code")==0 && child.getString("stdout")?.contains("uid=2000(shell)")==true)
            }
        }catch(e:Exception){lastError=e.message?:e.javaClass.simpleName;status()}
    }
}
