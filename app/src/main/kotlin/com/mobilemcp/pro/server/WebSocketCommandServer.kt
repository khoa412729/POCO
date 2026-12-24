package com.mobilemcp.pro.server

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.mobilemcp.pro.model.CommandRequest
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.service.CommandCatalog
import com.mobilemcp.pro.service.CommandQueue
import com.mobilemcp.pro.service.routeCommand
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class WebSocketCommandServer(
    port: Int,
    private val authToken: String,
    private val context: android.content.Context,
    private val onLog: (String) -> Unit,
    private val onConnectionChange: (Int) -> Unit,
    private val onStarted: () -> Unit,
    private val onFatal: () -> Unit
) : WebSocketServer(InetSocketAddress("127.0.0.1", port)) {

    companion object {
        private const val TAG = "WSCommandServer"
    }

    private val gson = Gson()
    private val terminal = TerminalTransport(context.applicationContext)
    private val processors=Runtime.getRuntime().availableProcessors()
    private fun lane(parallelism:Int=1) = java.util.concurrent.ThreadPoolExecutor(
        parallelism,parallelism,30L,java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue<Runnable>(maxOf(4,processors+parallelism))).apply { allowCoreThreadTimeOut(true) }
    private val executor = lane()
    /** The owner's own work on a screen takes its turn with the AI's, so the two never touch it at once. */
    internal fun <T> inTurn(work: () -> T): T = try { executor.submit(java.util.concurrent.Callable(work)).get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    private val capabilityExecutor = lane()
    private val statusExecutor = lane(processors)
    private val adbExecutor = lane()
    private val closing=java.util.concurrent.atomic.AtomicBoolean(false)
    private val connectedClients = java.util.concurrent.ConcurrentHashMap.newKeySet<WebSocket>()

    init { setReuseAddr(true); require(authToken.matches(Regex("[0-9a-f]{64}"))) }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        val remoteAddr = conn.remoteSocketAddress?.toString() ?: "unknown"
        Log.i(TAG, "Client connected: $remoteAddr")
        onLog("Client connected: $remoteAddr")

        val expected = "Bearer $authToken"
        val supplied = handshake.getFieldValue("Authorization") ?: ""
        if (conn.remoteSocketAddress?.address?.isLoopbackAddress != true ||
            !java.security.MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), supplied.toByteArray(Charsets.UTF_8))) {
            conn.close(4001, "Unauthorized")
            return
        }

        synchronized(connectedClients) {
            if(closing.get()) { conn.close(1001,"Server stopping"); return }
            connectedClients.add(conn)
        }
        onConnectionChange(connectedClients.size)
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        terminal.close(conn)
        val remoteAddr = conn.remoteSocketAddress?.toString() ?: "unknown"
        Log.i(TAG, "Client disconnected: $remoteAddr")
        onLog("Client disconnected: $remoteAddr")
        synchronized(connectedClients) {
            connectedClients.remove(conn)
        }
        onConnectionChange(connectedClients.size)
    }

    override fun onMessage(conn: WebSocket, message: String) {
        if (closing.get()) { conn.close(1001,"Server stopping"); return }
        if (!synchronized(connectedClients) { connectedClients.contains(conn) }) {
            conn.close(4001, "Unauthorized")
            return
        }
        // Native plans use a larger bounded transport envelope. Read-only job
        // status and cancellation never enter the UI mutation executor.
        if (message.toByteArray(Charsets.UTF_8).size > 65536) {
            conn.close(1009, "Request too large")
            return
        }
        val preliminary=try { gson.fromJson(message,CommandRequest::class.java) }
            catch(e: Exception) { sendError(conn,null,FailureCode.INVALID_REQUEST, "Invalid JSON"); return }
        if(preliminary==null){sendError(conn,null,FailureCode.INVALID_REQUEST, "Invalid request");return}
        if ((preliminary.expiresAtMs ?: Long.MAX_VALUE) <= System.currentTimeMillis()) {
            sendError(conn,preliminary.id,FailureCode.EXPIRED_BEFORE_START, "Expired before execution")
            return
        }
        if(preliminary.command=="terminal"){terminal.handle(conn,preliminary.params);return}
        val lane=when(CommandCatalog.queue(preliminary.command,preliminary.params)) {
            CommandQueue.IMMEDIATE -> {
                val jobs=com.mobilemcp.pro.service.NativeJobEngine.get(context)
                conn.send(gson.toJson(jobs.handle(preliminary)))
                return
            }
            CommandQueue.STATUS -> statusExecutor
            CommandQueue.ADB -> adbExecutor
            CommandQueue.BACKGROUND -> capabilityExecutor
            CommandQueue.FOREGROUND -> executor
        }
        try { lane.submit {
            if (closing.get() || !conn.isOpen || !synchronized(connectedClients) { connectedClients.contains(conn) }) return@submit
            try {
                if ((preliminary.expiresAtMs ?: Long.MAX_VALUE) <= System.currentTimeMillis()) {
                    sendError(conn, preliminary.id, FailureCode.EXPIRED_BEFORE_START, "Expired before execution")
                    return@submit
                }
                val request = preliminary
                if (request.command == null) {
                    sendError(conn, null, FailureCode.INVALID_REQUEST, "Missing 'command' field")
                    return@submit
                }

                onLog(">> " + request.command)

                val response = context.applicationContext.routeCommand(request)
                // Stamp the request ID onto the response
                val finalResponse = response.copy(id = request.id)
                val json = gson.toJson(finalResponse)
                conn.send(json)

                onLog("<< ${request.command}: ${if (finalResponse.success) "OK" else "ERR"}")

            } catch (e: JsonSyntaxException) {
                sendError(conn, null, FailureCode.INVALID_REQUEST, "Invalid JSON")
            } catch (e: Exception) {
                Log.e(TAG, "Error processing message", e)
                sendError(conn, preliminary.id, FailureCode.EXECUTION_FAILED, "Command execution failed: "+e.javaClass.simpleName)
            }
        } } catch (e: java.util.concurrent.RejectedExecutionException) { if(conn.isOpen) sendError(conn,preliminary.id,FailureCode.BUSY, "Busy: request not queued") }
    }

    override fun onError(conn: WebSocket?, ex: Exception) {
        Log.e(TAG, "WebSocket error", ex)
        onLog("Connection error")
        if (conn == null) onFatal()
    }

    override fun onStart() {
        Log.i(TAG, "WebSocket server started on port ${this.port}")
        onLog("Server started on port ${this.port}")
        connectionLostTimeout = 60
        onStarted()
    }

    private fun sendError(conn: WebSocket, id: String?, code: FailureCode, message: String) {
        val response = CommandResponse.failure(id, code, message)
        conn.send(gson.toJson(response))
        onLog("<< ERROR: $message")
    }

    fun shutdown() {
        if(!closing.compareAndSet(false,true))return
        try {
            executor.shutdownNow()
            capabilityExecutor.shutdownNow()
            statusExecutor.shutdownNow()
            adbExecutor.shutdownNow()
            terminal.shutdown()
            stop(1000)
        } catch (e: Exception) {
            Log.e(TAG, "Error shutting down", e)
        }
    }
}
