package com.mobilemcp.pro.service
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import com.google.gson.*
import com.mobilemcp.pro.model.FailureCode

/** Reads from the places updates come from. What goes wrong there has a code and a sentence of its own. */
internal object ReleaseHttp {
    private const val CONNECT_MS=15000
    private const val READ_MS=60000
    private const val RETRIES=2
    private const val BACKOFF_MS=250
    private fun request(address: String): HttpURLConnection {
        val url = URL(address)
        require(url.protocol == "https" || url.protocol == "http")
        return (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = RequestDeadline.timeout(CONNECT_MS)
            readTimeout = RequestDeadline.timeout(READ_MS)
            setRequestProperty("User-Agent", "POCO-ApplicationLifecycle")
            instanceFollowRedirects = true
        }
    }
    private fun host(address: String): String = try { URL(address).host }
        catch (e: java.net.MalformedURLException) { throw InvalidArgument("source","Not a web address: "+address.take(120)) }

    /** Lets a good answer through. */
    fun accept(status: Int, host: String, remaining: String? = null) {
        when {
            status in 200..299 -> return
            status == 404 || status == 410 -> throw Refusal(FailureCode.SOURCE_NOT_FOUND,"source","$host has nothing at this address (HTTP $status)")
            status == 429 || remaining == "0" -> throw Refusal(FailureCode.SOURCE_REFUSED,"source","$host has reached its rate limit (HTTP $status)")
            else -> throw Refusal(FailureCode.SOURCE_REFUSED,"source","$host refused the request (HTTP $status)")
        }
    }
    /** Names a lost connection or an unreadable answer. Anything else, such as a full disk, stays what it is. */
    fun <T> reading(host: String, work: () -> T): T = try { work() } catch (e: IOException) {
        if (e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException ||
            e is javax.net.ssl.SSLException || e is java.io.EOFException || e is java.net.ProtocolException)
            throw Refusal(FailureCode.NETWORK_UNAVAILABLE,"source","$host did not answer (${e.javaClass.simpleName})")
        throw e
    } catch (e: JsonParseException) { throw unreadable(host) } catch (e: IllegalStateException) { throw unreadable(host) }
    private fun unreadable(host: String) = Refusal(FailureCode.SOURCE_REFUSED,"source","$host did not answer in the expected form")

    private fun <T> visit(address: String, type: String?, use: (HttpURLConnection) -> T): T {
        val conn=request(address)
        try {
            type?.let { conn.setRequestProperty("Accept",it) }
            accept(conn.responseCode,conn.url.host,conn.getHeaderField("X-RateLimit-Remaining"))
            return use(conn)
        } finally { conn.disconnect() }
    }
    fun <T> read(address: String, type: String? = null, use: (HttpURLConnection) -> T): T = reading(host(address)) { visit(address,type,use) }
    fun json(address: String, type: String? = null): JsonElement = reading(host(address)) { persistent(address,type) }
    private fun persistent(address: String, type: String?): JsonElement {
        var attempt=0
        while(true){
            try{
                return visit(address,type) { conn -> conn.inputStream.bufferedReader().use{JsonParser.parseReader(it)} }
            }catch(e:IOException){
                val transient=e is java.net.SocketTimeoutException || e is java.net.SocketException
                if(!transient || attempt>=RETRIES || Thread.currentThread().isInterrupted)throw e
                attempt++
            }
            Thread.sleep(RequestDeadline.timeout(BACKOFF_MS*attempt).toLong())
        }
    }
    fun table(address: String, type: String? = null): JsonObject = reading(host(address)) { json(address,type).asJsonObject }
}

private val packageFiles = setOf("apk","apks","xapk")
internal fun isPackageFile(name: String) = name.substringAfterLast('.').lowercase() in packageFiles

/** App files a GitLab release only links to in its text, as file name and address. */
internal fun linkedPackages(text: String, site: String, project: String): List<Pair<String,String>> =
    Regex("""\]\(([^)\s]+)\)""").findAll(text).map { it.groupValues[1] }
        .map { if(it.startsWith("/uploads/")) "$site/-/project/$project$it" else it }
        .filter { it.startsWith("https://") || it.startsWith("http://") }
        .map { it.substringBefore('?').substringBefore('#').substringAfterLast('/') to it }
        .filter { isPackageFile(it.first) }.distinct().toList()

/** One name for one file of one release, so that looking again finds what is already here. */
internal fun preparedName(file: String, url: String, digest: String?, version: String?): String {
    val identity=digest?.removePrefix("sha256:") ?: java.security.MessageDigest.getInstance("SHA-256")
        .digest((url+"\n"+version.orEmpty()).toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    return identity.take(24)+"-"+file
}
/** A kept file is that release when it is the app, and the version where the source names one. */
internal fun samePackage(apk: JsonObject, pkg: String, code: Long?): Boolean =
    apk.get("package")?.asString==pkg && (code==null || apk.get("version_code")?.asLong==code)

/** Clears a cache of everything the last look did not name. A look that failed for any app clears nothing. */
internal fun keepOnlyNamed(folder: java.io.File, result: JsonObject) {
    val names=HashSet<String>()
    var failed=false
    fun read(e: JsonElement) {
        if(e.isJsonArray) e.asJsonArray.forEach(::read)
        if(e.isJsonObject) for((k,v) in e.asJsonObject.entrySet()) {
            if(k=="error" && !v.isJsonNull) failed=true
            if(k=="name" && v.isJsonPrimitive) names.add(v.asString)
            read(v)
        }
    }
    read(result)
    if(!failed) folder.listFiles()?.filter { it.isFile && it.name !in names }?.forEach { it.delete() }
}
