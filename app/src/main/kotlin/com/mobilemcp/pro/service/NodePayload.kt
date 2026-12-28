package com.mobilemcp.pro.service

import android.content.Context
import android.system.Os
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest
import java.security.DigestInputStream
import java.util.zip.ZipInputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Native executables come only from the installed APK. No runtime download or chmod. */
internal class NodePayload private constructor(val home: File, val tree: File, val node: File, val tmp: File, private val agents: Map<String, String>) {
    companion object {
        private val streams = Executors.newCachedThreadPool()
        private fun node(c: Context) = File(c.applicationInfo.nativeLibraryDir,"libpoco_node.so")
        fun available(c: Context) = node(c).canExecute()

        @Synchronized fun prepare(c: Context): NodePayload {
            val root = File(c.noBackupFilesDir,"computing").apply { mkdirs() }
            val home = File(root,"home").apply { mkdirs() }
            val digest = c.assets.open("poco-runtime.sha256").bufferedReader().use { it.readText().trim() }
            require(digest.matches(Regex("[a-f0-9]{64}")))
            val dest = File(root,"runtime-$digest")
            if (!dest.isDirectory) {
                val stage = File(root,"unpacking")
                if (stage.exists()) check(stage.deleteRecursively())
                check(stage.mkdir())
                val hash = MessageDigest.getInstance("SHA-256")
                DigestInputStream(c.assets.open("poco-runtime.zip").buffered(131072),hash).use { input ->
                    val zip = ZipInputStream(input)
                    val buffer = ByteArray(65536)
                    while (true) {
                        val item = zip.nextEntry ?: break
                        require(!item.name.startsWith("/") && ".." !in item.name.split('/'))
                        val target = File(stage,item.name)
                        if (item.isDirectory) target.mkdirs() else {
                            target.parentFile!!.mkdirs()
                            target.outputStream().use { out ->
                                while (true) {
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer,0,n)
                                }
                            }
                        }
                    }
                    // Consume central directory bytes not yet buffered by ZipInputStream.
                    while (input.read(buffer) >= 0) {}
                    zip.close()
                }
                check(hash.digest().joinToString("") { "%02x".format(it) } == digest)
                check(stage.renameTo(dest))
                root.listFiles()?.filter { it.name.startsWith("runtime-") && it != dest }?.forEach { it.deleteRecursively() }
            }
            val binary = node(c)
            // APK install paths may change on replacement. Refresh SONAME links, not ELF files.
            val bin = File(root,"bin").apply { mkdirs() }
            fun link(alias: String, target: File) {
                require(!alias.contains('/') && target.isFile)
                val file = File(bin,alias)
                if (runCatching { Os.readlink(file.path) }.getOrNull() != target.path) {
                    file.delete()
                    Os.symlink(target.path,file.path)
                }
            }
            link("node",binary)
            val libs = JsonParser.parseString(File(dest,"libraries.json").readText()).asJsonObject
            for ((name,value) in libs.entrySet()) link(name, File(binary.parentFile,value.asString))
            val token = checkNotNull(c.getSharedPreferences("local_pilot",Context.MODE_PRIVATE).getString("token",null))
            require(token.matches(Regex("[0-9a-f]{64}")))
            File(dest,"droidpilot.token").writeText(token)
            return NodePayload(home,dest,binary,c.cacheDir,runCatching { NativeCodex.prepare(c) }.getOrDefault(emptyMap()) +
                runCatching { NativeClaude.prepare(c) }.getOrDefault(emptyMap()))
        }
    }

    fun process(vararg args: String): ProcessBuilder {
        val bin = File(home.parentFile,"bin").path
        return ProcessBuilder(listOf(node.path) + args).directory(home).apply {
            environment().apply {
                put("HOME",home.path)
                put("TMPDIR",tmp.path)
                put("SHELL","/system/bin/sh")
                put("PATH","$bin:/system/bin:/system/xbin")
                put("LD_LIBRARY_PATH",bin)
                put("OPENSSL_CONF","/dev/null")
                put("POCO",File(tree,"poco.cjs").path)
                put("POCO_TERMINAL",File(tree,"poco-terminal.cjs").path)
                put("POCO_ANDROID",File(tree,"poco-android.cjs").path)
                putAll(agents)
                if (agents.containsKey("POCO_CODEX_BINARY")) put("POCO_CODEX",File(tree,"codex.cjs").path)
                if (agents.containsKey("POCO_CLAUDE_BINARY")) put("POCO_CLAUDE",File(tree,"claude.cjs").path)
                put("NOVA",File(tree,"poco.cjs").path)
                put("NOVA_TERMINAL",File(tree,"poco-terminal.cjs").path)
                put("NOVA_ANDROID",File(tree,"poco-android.cjs").path)
                put("NODE_OPTIONS","--require="+File(tree,"host.cjs").path)
            }
        }
    }

    private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()
    fun activeCount() = active.size
    fun remoteProcessCount(): Int = runCatching {
        val data = JsonParser.parseString(File(home,".nova-rdc-work").readText()).asJsonObject
        val pid = data["pid"].asInt
        if (File("/proc/$pid").exists()) data["active"].asInt else 0
    }.getOrDefault(0)
    /** The same processes by name, for the owner's screen. */
    fun remoteWork(): List<Work> = runCatching {
        val data = JsonParser.parseString(File(home,".nova-rdc-work").readText()).asJsonObject
        if (!File("/proc/"+data["pid"].asInt).exists()) emptyList() else data.getAsJsonArray("items").map { it.asJsonObject }.map { item ->
            val place = when (item["place"].asString) { "debian" -> Where.DEBIAN; "shell" -> Where.SHELL; else -> Where.PHONE }
            WorkWords.work(item.getAsJsonArray("names").map { it.asString }, place, item["since"].asLong, "từ xa")
        }
    }.getOrDefault(emptyList())
    /** Ask the verified local stdio worker to drain before its parent CLI exits. */
    fun requestRemoteShutdown(requestedAt:Long) {
        val pid=runCatching {
            JsonParser.parseString(File(home,".nova-rdc-work").readText()).asJsonObject["pid"].asInt
        }.getOrNull() ?: return
        val proc=File("/proc/$pid")
        val expected=File(tree,"node_modules/@wonderwhy-er/desktop-commander/dist/index.js").canonicalFile
        val verified=runCatching {
            pid>0 && pid!=android.os.Process.myPid() &&
                Os.stat(proc.path).st_uid==android.os.Process.myUid() &&
                File(proc,"cmdline").readText().split('\u0000').any { it.endsWith("/@wonderwhy-er/desktop-commander/dist/index.js") && File(it).canonicalFile==expected }
        }.getOrDefault(false)
        if(!verified)return
        runCatching { Os.kill(pid,android.system.OsConstants.SIGTERM) }.getOrElse { return }
        val receipt=File(home,".nova-rdc-shutdown.json")
        val until=android.os.SystemClock.elapsedRealtime()+6000L
        while(android.os.SystemClock.elapsedRealtime()<until) {
            val done=runCatching {
                val r=JsonParser.parseString(receipt.readText()).asJsonObject
                r["requested_at_ms"].asLong>=requestedAt && r["state"].asString=="completed"
            }.getOrDefault(false)
            if(done)return
            Thread.sleep(50)
        }
    }

    /** The CLI can exit before its worker writes the final receipt. Reconcile
     * the recorded processes after the parent is stopped, without inventing
     * an exit code, signal or remote side-effect result. */
    @Synchronized fun reconcileRemoteShutdown(requestedAt:Long) {
        val file=File(home,".nova-rdc-shutdown.json")
        val receipt=runCatching { JsonParser.parseString(file.readText()).asJsonObject }.getOrNull() ?: return
        if ((receipt.get("requested_at_ms")?.asLong ?: 0L)<requestedAt) return
        val currentBoot=runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrNull()
        val updated=reconcileShutdownReceipt(receipt,System.currentTimeMillis(),currentBoot,
            startTicks={ pid -> runCatching { procStartTicks(File("/proc/$pid/stat").readText()) }.getOrNull() }) { pid ->
            try {
                Os.kill(pid,0)
                false
            } catch(e:android.system.ErrnoException) {
                e.errno==android.system.OsConstants.ESRCH
            }
        } ?: return
        if(updated.get("state")==receipt.get("state") &&
            updated.get("processes")==receipt.get("processes") &&
            updated.get("worker_absent")==receipt.get("worker_absent")) return
        val temp=File(home,".nova-rdc-shutdown.reconcile")
        temp.writeText(updated.toString())
        android.system.Os.chmod(temp.path,384)
        check(temp.renameTo(file))
    }

    private val line = GuestLine { process(File(tree,"poco.cjs").path,"--watch").redirectError(File("/dev/null")).start() }
    /** For what the app itself asks Debian, every few seconds and briefly. */
    fun ask(question: JsonObject): JsonObject = line.ask(question)
    fun hangUp() = line.close()

    fun cancelActive() {
        line.close()
        for (p in active.toList()) {
            p.destroy()
            if (!p.waitFor(1,TimeUnit.SECONDS)) p.destroyForcibly()
        }
    }

    fun invoke(params: JsonObject): JsonObject {
        RequestDeadline.checkTime()
        val child = process(File(tree,"poco.cjs").path,"--json").start()
        val tracked = params.get("action")?.asString != "probe"
        if (tracked) active.add(child)
        val output = streams.submit<String> { child.inputStream.bufferedReader().use { it.readText() } }
        val errors = streams.submit<String> { child.errorStream.bufferedReader().use { reader ->
            val first = reader.readLine()?.take(160).orEmpty()
            val buffer = CharArray(4096)
            while (reader.read(buffer) >= 0) {}
            first
        } }
        try {
            child.outputStream.bufferedWriter().use { it.write(params.toString()) }
            val deadline = RequestDeadline.value()
            if (deadline == null) child.waitFor()
            else if (!child.waitFor(RequestDeadline.remaining(Long.MAX_VALUE),TimeUnit.MILLISECONDS))
                throw java.util.concurrent.TimeoutException("Compute deadline")
            val raw = output.get()
            val reply = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            if (reply != null) return reply
            val diagnostic = errors.get()
            val category = when {
                "LINK EXECUTABLE" in diagnostic -> "NATIVE_LINK_FAILED"
                "MODULE_NOT_FOUND" in diagnostic -> "NODE_MODULE_MISSING"
                else -> "NODE_PROCESS_FAILED"
            }
            return NativeCapabilities.objectOf("error" to category, "process_exit" to child.exitValue(),
                "library" to Regex("lib[\\w.+-]+\\.so[.0-9]*").find(diagnostic)?.value)
        } finally {
            if (child.isAlive) child.destroyForcibly()
            active.remove(child)
        }
    }
}


// A PID is only an identifier within its boot and process lifetime.
internal fun procStartTicks(stat:String):String? =
    stat.substringAfterLast(')').trim().split(Regex("\\s+")).getOrNull(19)?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }

internal fun reconcileShutdownReceipt(receipt:JsonObject,now:Long,currentBoot:String?=null,
    startTicks:(Int)->String?={null},absent:(Int)->Boolean):JsonObject? {
    if(receipt.get("state")?.asString !in setOf("requested","partial")) return null
    fun string(obj:JsonObject,key:String)=obj.get(key)?.takeUnless { it.isJsonNull }?.asString
    val oldBoot=string(receipt,"boot_id")
    val rebooted=!oldBoot.isNullOrBlank() && !currentBoot.isNullOrBlank() && oldBoot!=currentBoot
    fun gone(pid:Int,oldStart:String?):Boolean {
        if(pid<=0)return false
        if(rebooted || absent(pid))return true
        val actual=startTicks(pid)
        return !oldStart.isNullOrBlank() && !actual.isNullOrBlank() && oldStart!=actual
    }
    val worker=receipt.get("worker_pid")?.asInt ?: return null
    if(receipt.get("worker_absent")?.asBoolean!=true && !gone(worker,string(receipt,"worker_start_ticks")))return null
    if(receipt.get("processes")?.isJsonArray != true)return null
    val out=receipt.deepCopy()
    var allAbsent=true
    for(row in out.getAsJsonArray("processes")) {
        val item=row.asJsonObject
        val pid=item.get("pid")?.takeUnless { it.isJsonNull }?.asInt
        val ended=item.get("local_exit_observed")?.asBoolean==true ||
            item.get("local_process_absent")?.asBoolean==true || (pid!=null && gone(pid,string(item,"start_ticks")))
        item.addProperty("local_process_absent",ended)
        if(!ended)allAbsent=false
    }
    out.addProperty("state",if(allAbsent)"completed" else "partial")
    out.addProperty("completed_at_ms",now)
    out.addProperty("verification",if(rebooted)"android_boot_identity_changed" else "post_shutdown_process_observation")
    out.addProperty("worker_absent",true)
    return out
}
