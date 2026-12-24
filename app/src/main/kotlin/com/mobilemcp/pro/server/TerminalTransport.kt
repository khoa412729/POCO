package com.mobilemcp.pro.server

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.google.gson.JsonObject
import com.mobilemcp.pro.service.EmbeddedShell
import org.java_websocket.WebSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Streaming process client over the existing authenticated, loopback-only WebSocket. */
internal class TerminalTransport(private val context:Context) {
    private val sessions=ConcurrentHashMap<WebSocket,Session>()
    private val workers=Executors.newCachedThreadPool()
    private var closed=false
    private fun send(conn:WebSocket,event:String,vararg fields:Pair<String,Any>) {
        if(!conn.isOpen)return
        val json=JsonObject().apply{
            addProperty("event",event)
            for((key,value) in fields)when(value){
                is Number->addProperty(key,value)
                is Boolean->addProperty(key,value)
                else->addProperty(key,value.toString())
            }
        }
        conn.send(json.toString())
    }
    private inner class Session(val conn:WebSocket,val rows:Int,val cols:Int) {
        @Volatile var process:EmbeddedShell.RemoteProcess?=null
        @Volatile var input:java.io.OutputStream?=null
        @Volatile var closed=false
        private val inputWorker=Executors.newSingleThreadExecutor()
        fun start(argv:List<String>) {
            workers.execute{
                var fine=false
                val seen=com.mobilemcp.pro.service.LiveWork.begin("Chạy lệnh shell",com.mobilemcp.pro.service.Where.SHELL)
                try{
                    if(closed)return@execute
                    val p=EmbeddedShell.spawn(context,argv,mergeError=false,rows=rows,cols=cols)
                    synchronized(this){
                        if(closed){p.terminate();p.close();return@execute}
                        process=p
                        input=ParcelFileDescriptor.AutoCloseOutputStream(p.stdin)
                    }
                    send(conn,"ready")
                    fun pump(fd:ParcelFileDescriptor,event:String)=workers.submit{
                        ParcelFileDescriptor.AutoCloseInputStream(fd).use{stream->
                            val buffer=ByteArray(16384)
                            while(true){
                                val n=stream.read(buffer);if(n<0)break
                                send(conn,event,"data" to Base64.encodeToString(buffer,0,n,Base64.NO_WRAP))
                            }
                        }
                    }
                    val out=pump(p.stdout,"stdout")
                    val err=p.stderr?.let{pump(it,"stderr")}
                    val exit=p.waitFor()
                    out.get();err?.get()
                    fine=exit==0
                    send(conn,"exit","code" to exit)
                }catch(e:Exception){
                    if(!closed)send(conn,"error","message" to (e.message?:e.javaClass.simpleName))
                }finally{
                    com.mobilemcp.pro.service.LiveWork.end(seen,fine)
                    sessions.remove(conn,this)
                    close()
                }
            }
        }
        private val pty get()=rows>0 && cols>0
        private fun frame(kind:Char,bytes:ByteArray)=java.nio.ByteBuffer.allocate(5+bytes.size)
            .put(kind.code.toByte()).putInt(bytes.size).put(bytes).array()
        fun write(bytes:ByteArray) { enqueue(if(pty)frame('D',bytes) else bytes) }
        fun resize(rows:Int,cols:Int) {
            if(pty)enqueue(frame('W',java.nio.ByteBuffer.allocate(4).putShort(rows.toShort()).putShort(cols.toShort()).array()))
        }
        private fun enqueue(bytes:ByteArray) {
            inputWorker.execute{
                try{input?.apply{write(bytes);flush()}}
                catch(e:Exception){if(!closed)send(conn,"error","message" to (e.message?:"Input unavailable"))}
            }
        }
        fun eof(){if(pty)enqueue(frame('E',byteArrayOf())) else inputWorker.execute{try{input?.close()}catch(_:Exception){};input=null}}
        fun close(){
            val p=synchronized(this){if(closed)return;closed=true;process}
            inputWorker.shutdownNow()
            // The child belongs to this authenticated socket; release it on disconnect.
            val cleanup=Runnable {
                try{if(p?.status()?.getBoolean("alive")==true)p.terminate()}catch(_:Exception){}
                try{input?.close()}catch(_:Exception){}
                try{p?.close()}catch(_:Exception){}
            }
            // A socket-close callback can race transport shutdown.
            try { workers.execute(cleanup) }
            catch(_:java.util.concurrent.RejectedExecutionException) { cleanup.run() }
        }
    }
    @Synchronized fun handle(conn:WebSocket,params:JsonObject?) {
        if(closed)return
        try{
            val p=params?:error("Missing terminal parameters")
            when(p.get("op")?.asString){
                "open"->{
                    val argv=p.getAsJsonArray("argv").map{it.asString}
                    require(argv.isNotEmpty())
                    val s=Session(conn,p.get("rows")?.asInt?:0,p.get("cols")?.asInt?:0)
                    check(sessions.putIfAbsent(conn,s)==null){"Terminal already open"}
                    s.start(argv)
                }
                "stdin"->(sessions[conn]?:error("Terminal not open")).write(Base64.decode(p.get("data").asString,Base64.DEFAULT))
                "resize"->(sessions[conn]?:error("Terminal not open")).resize(p.get("rows").asInt,p.get("cols").asInt)
                "eof"->(sessions[conn]?:error("Terminal not open")).eof()
                "terminate"->close(conn)
                else->error("Unknown terminal operation")
            }
        }catch(e:Exception){send(conn,"error","message" to (e.message?:e.javaClass.simpleName))}
    }
    fun close(conn:WebSocket){sessions.remove(conn)?.close()}
    @Synchronized fun shutdown(){
        if(closed)return
        closed=true
        for(conn in sessions.keys.toList())close(conn)
        workers.shutdown()
    }
}
