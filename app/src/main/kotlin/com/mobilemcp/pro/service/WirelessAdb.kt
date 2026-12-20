package com.mobilemcp.pro.service

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.gson.JsonObject
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.security.KeyStore
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.Date
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import javax.security.auth.x500.X500Principal

/** Wireless ADB connection management with a separate, encrypted client identity. */
internal object WirelessAdb {
    private val lock=Any()
    private var activeStreams=0
    @Volatile private var needsReconnect=false
    private var recovery:java.util.concurrent.ScheduledExecutorService?=null
    private fun preferences(c:Context)=c.getSharedPreferences("wireless_adb_connection",Context.MODE_PRIVATE)
    @Volatile private var lastRecoveredAt:Long=0
    @Volatile private var recoveries:Long=0
    @Synchronized fun startRecovery(c:Context){
        if(recovery!=null)return
        val app=c.applicationContext
        recovery=java.util.concurrent.Executors.newSingleThreadScheduledExecutor().also{
            it.scheduleWithFixedDelay({
                try{
                    val policy = Connectivity.prepare(app)
                    synchronized(lock) { recoverIfIdle(app, scheduled = true) }
                    // Binder activation borrows a stream. Never hold lock across its rendezvous.
                    if (policy.warmShell && status(app)["connected"].asBoolean) EmbeddedShell.start(app)
                }catch(e:Exception){lastError=e.javaClass.simpleName}
            },0,5,TimeUnit.SECONDS)
        }
    }
    // Called under lock before borrowing a stream or from the periodic health check.
    // Restore the connection only. Never execute a caller's action twice.
    private fun recoverIfIdle(c: Context, scheduled: Boolean = false) {
        if (activeStreams != 0 || !preferences(c).getBoolean("reconnect", false)) return
        if (!needsReconnect && manager?.isConnected == true) {
            Connectivity.connected(c, fresh = false)
            return
        }
        RequestDeadline.checkTime()
        try { manager?.disconnect() } catch (_: Exception) {}
        manager = null
        if (preferences(c).getBoolean("discovered", false) && Connectivity.wireless(c) == false) return
        val saved = preferences(c).getString("last_success", null)
        val ep = saved?.let { runCatching { parseEndpoint(it) }.getOrNull() }
        val direct = ep?.takeUnless { preferences(c).getBoolean("discovered", false) }
            ?.let { connect(c, it.second, it.first) }
        RequestDeadline.checkTime()
        val result = if (direct?.get("connected")?.asBoolean == true) direct else connect(c, null)
        if (result.get("connected").asBoolean) {
            lastRecoveredAt = System.currentTimeMillis()
            recoveries++
        } else if (scheduled && lastError == DISCOVERY_TIMEOUT) {
            Connectivity.discoveryTimedOut(c)
        }
    }

    @Synchronized fun stopRecovery(){
        recovery?.shutdownNow();recovery=null
    }

    @Volatile private var manager:AbsAdbConnectionManager?=null
    @Volatile private var lastError:String?=null
    @Volatile private var lastEndpoint:String?=null
    @Volatile private var localEndpoint:String?=null

    // The same libadb Android discovery used by connectTls filters for this device.
    // Retain its resolved port so guest builds without mDNS can also connect.
    private const val DISCOVERY_TIMEOUT = "LocalAdbDiscoveryTimeout"
    private class DiscoveryTimeout : java.util.concurrent.TimeoutException()

    private fun discover(c: Context): Pair<String, Int> {
        val found = CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<Pair<String, Int>>()
        val mdns = AdbMdns(c, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { address, port ->
            val host = address?.hostAddress
            if (host != null && port in 1..65535 && result.compareAndSet(null, host to port)) found.countDown()
        }
        try {
            mdns.start()
            if (!found.await(RequestDeadline.remaining(10000), TimeUnit.MILLISECONDS)) {
                RequestDeadline.checkTime()
                throw DiscoveryTimeout()
            }
            return result.get()
        } finally { mdns.stop() }
    }

    fun parseEndpoint(raw:String):Pair<String,Int>{
        val text=raw.trim()
        val host=if(text.contains(":"))text.substringBeforeLast(":").removePrefix("[").removeSuffix("]") else "127.0.0.1"
        val port=text.substringAfterLast(":").toIntOrNull()
        require(host.isNotBlank() && port!=null && port in 1..65535){"Enter IP:port or a port from 1 to 65535"}
        return host to port
    }
    private fun identity(c:Context):Pair<PrivateKey,Certificate>{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        val alias="droidpilot-adb-storage"
        val key=(ks.getKey(alias,null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val f=java.io.File(c.filesDir,"wireless-adb.identity")
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        if(f.isFile){
            val raw=f.readBytes()
            cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,raw.copyOfRange(0,12)))
            val buffer=java.nio.ByteBuffer.wrap(cipher.doFinal(raw.copyOfRange(12,raw.size)))
            val priv=ByteArray(buffer.int).also{buffer.get(it)}
            val cert=ByteArray(buffer.remaining()).also{buffer.get(it)}
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(priv)) to
                CertificateFactory.getInstance("X.509").generateCertificate(cert.inputStream())
        }
        val pair=KeyPairGenerator.getInstance("RSA").apply{initialize(2048)}.generateKeyPair()
        val subject=X500Principal("CN=POCO")
        val now=System.currentTimeMillis()
        val holder=JcaX509v3CertificateBuilder(subject,BigInteger(160,java.security.SecureRandom()).abs().add(BigInteger.ONE),
            Date(now-86400000L),Date(now+315576000000L),subject,pair.public)
            .build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
        val cert=CertificateFactory.getInstance("X.509").generateCertificate(holder.encoded.inputStream())
        val priv=pair.private.encoded
        val payload=java.nio.ByteBuffer.allocate(4+priv.size+holder.encoded.size).putInt(priv.size).put(priv).put(holder.encoded).array()
        cipher.init(Cipher.ENCRYPT_MODE,key)
        val tmp=java.io.File(f.parentFile,f.name+".tmp")
        tmp.writeBytes(cipher.iv+cipher.doFinal(payload))
        check(tmp.renameTo(f)){"Cannot persist ADB identity"}
        return pair.private to cert
    }
    private fun client(c:Context):AbsAdbConnectionManager{
        manager?.let{return it}
        val (key,cert)=identity(c)
        return object:AbsAdbConnectionManager(){
            override fun getPrivateKey()=key
            override fun getCertificate()=cert
            override fun getDeviceName()="POCO"
        }.apply{
            setApi(Build.VERSION.SDK_INT)
            setTimeout(10,TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)
        }.also{manager=it}
    }
    fun status(c:Context)=JsonObject().apply{
        val m=manager
        val connected=try{!needsReconnect && m?.isConnected==true}catch(_:Exception){false}
        addProperty("client","libadb-android 3.1.1")
        addProperty("identity_created",java.io.File(c.filesDir,"wireless-adb.identity").isFile)
        addProperty("connected",connected)
        addProperty("endpoint",lastEndpoint)
        if (connected) addProperty("local_endpoint",localEndpoint)
        addProperty("last_error",lastError)
        addProperty("recovery_pending",needsReconnect)
        addProperty("auto_reconnect",preferences(c).getBoolean("reconnect",false))
        addProperty("recovery_count",recoveries)
        addProperty("last_recovery_ms",lastRecoveredAt)
        addProperty("pairing_notification_state",AdbPairingNotificationService.state)
        addProperty("pairing_endpoint",AdbPairingNotificationService.endpoint)
        if(connected)try{addProperty("protocol_version",m?.adbConnection?.protocolVersion)}catch(_:Exception){}
    }
    fun pair(c:Context,port:Int,code:String,host:String="127.0.0.1"):JsonObject=synchronized(lock){
        try{
            val ok=client(c).pair(host,port,code)
            lastError=if(ok)null else "Pairing did not complete"
            status(c).apply{addProperty("paired",ok)}
        }catch(e:Exception){lastError=e.javaClass.simpleName;status(c).apply{addProperty("paired",false)}}
    }
    fun connect(c:Context,port:Int?,host:String="127.0.0.1"):JsonObject=synchronized(lock){
        try{
            val m=client(c)
            val ep = if (port == null) discover(c) else host to port
            RequestDeadline.checkTime()
            val resolved = if (':' in ep.first) "[${ep.first}]:${ep.second}" else "${ep.first}:${ep.second}"
            val ok = m.connect(ep.first, ep.second)
            if (ok) {
                lastEndpoint = resolved
                localEndpoint = if (port == null || runCatching {
                    val address = java.net.InetAddress.getByName(ep.first)
                    address.isLoopbackAddress || java.net.NetworkInterface.getByInetAddress(address) != null
                }.getOrDefault(false)) resolved else null
                preferences(c).edit().putBoolean("discovered",port == null).apply()
            }
            lastError=if(ok || m.isConnected)null else "ADB connection not established"
            if(ok && port!=null)preferences(c).edit().putString("last_success","$host:$port").apply()
            if (ok) needsReconnect = false
            if (ok || m.isConnected) {
                preferences(c).edit().putBoolean("reconnect",true).apply()
                Connectivity.connected(c, fresh = ok && localEndpoint != null)
            }
        }catch(_:DiscoveryTimeout){lastError=DISCOVERY_TIMEOUT
        }catch(e:Exception){lastError=e.javaClass.simpleName}
        status(c)
    }
    fun <T> withConnection(c:Context,action:(AbsAdbConnectionManager)->T):T {
        val m=synchronized(lock){
            RequestDeadline.checkTime()
            recoverIfIdle(c)
            RequestDeadline.checkTime()
            client(c).also {
                check(it.isConnected){"ADB not connected"}
                activeStreams++
            }
        }
        try { return action(m) }
        catch (error: java.io.IOException) {
            synchronized(lock) {
                if (manager === m && (error is java.net.SocketException || error is java.io.EOFException || !m.isConnected))
                    needsReconnect = true
            }
            throw error
        } finally { synchronized(lock){activeStreams--} }
    }
    fun probe(c:Context):JsonObject {
        val result=JsonObject()
        try {
            // Only id is read-only and safe to repeat after a truncated ADB response.
            val output=withConnection(c){m->
                var attempt=0
                while(true){
                    try { return@withConnection AdbPackageInstaller.probeIdentity(m) }
                    catch(e:java.io.EOFException){
                        if(++attempt>=3)throw e
                        result.addProperty("truncated_responses",attempt)
                        Thread.sleep(RequestDeadline.timeout(50*attempt).toLong())
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("Missing identity")
            }
            result.addProperty("shell_identity",output.trim())
            result.addProperty("outcome_verified",Regex("uid=2000\\(shell\\)").containsMatchIn(output))
        }catch(e:Exception){
            if(e is java.io.IOException && manager?.isConnected==true)needsReconnect=true
            result.addProperty("outcome_verified",false);result.addProperty("probe_error",e.message?:e.javaClass.simpleName)}
        return status(c).apply { result.entrySet().forEach { add(it.key, it.value) } }
    }
    fun disconnect(c:Context, preserveResume:Boolean=false):JsonObject=synchronized(lock){
        if (!preserveResume) preferences(c).edit().putBoolean("reconnect",false).apply()
        Connectivity.disconnected(c)
        needsReconnect=false
        try{manager?.disconnect();lastError=null}catch(e:Exception){lastError=e.javaClass.simpleName}
        status(c)
    }
}
