package com.mobilemcp.pro.service

import android.content.Context
import android.content.pm.PackageManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest

private val packageFiles = setOf("apk","apks","xapk")
internal fun isPackageFile(name: String) = name.substringAfterLast('.').lowercase() in packageFiles

/** The part of a package of several files that holds the app itself. */
internal fun baseEntry(names: List<String>, pkg: String?): String? =
    names.singleOrNull { n -> n.substringAfterLast('/').lowercase().let { it == "base.apk" || it == "base-master.apk" || pkg != null && it == pkg.lowercase() + ".apk" } } ?: names.singleOrNull()

/** Reads a package file, and hands one of several parts to Android's installer. */
internal class PackageFiles(private val context: Context) {
    private fun obj(vararg v: Pair<String, Any?>) = Gson().toJsonTree(v.toMap()).asJsonObject
    private fun abiRank(name: String): Int {
        val n = name.lowercase().replace('_','-')
        val known = listOf("arm64-v8a","armeabi-v7a","x86-64","x86","aarch64","arm64","armv7")
        val found = known.firstOrNull { Regex("(^|[^a-z0-9])"+it+"([^a-z0-9]|$)").containsMatchIn(n) }
        val normalized = when(found) {"aarch64","arm64" -> "arm64-v8a"; "armv7" -> "armeabi-v7a"; "x86-64" -> "x86_64"; else -> found}
        if(normalized == null) return android.os.Build.SUPPORTED_ABIS.size
        val i = android.os.Build.SUPPORTED_ABIS.indexOf(normalized)
        return if(i < 0) Int.MAX_VALUE else i
    }
    private fun unpack(p: JsonObject, archive: File, root: File): JsonObject {
        val created = mutableListOf<File>()
        val records = mutableListOf<JsonObject>()
        try {
            java.util.zip.ZipFile(archive).use { zip ->
                val selected = p.getAsJsonArray("entries")?.map{it.asString}
                val all = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(".apk",true) }
                val entries = if(selected==null) all else selected.map { name -> all.single { it.name==name } }
                require(entries.isNotEmpty()) { "No APK entries" }
                for(e in entries) {
                    val part=zip.getInputStream(e).use { BridgeStreams.part(it,root,null,e.size) }
                    if(!part.reused)created.add(part.file)
                    records.add(obj("name" to part.file.name,"entry" to e.name,"sha256" to part.digest,
                        "size" to part.file.length(),"reused" to part.reused,
                        "abi_compatible" to (abiRank(e.name) != Int.MAX_VALUE)))
                }
            }
            return obj("archive" to archive.name,"files" to records)
        } catch(e:Exception) {
            created.forEach{it.delete()}
            throw e
        }
    }
    private fun archiveParts(p:JsonObject, archive:File, root:File):JsonObject {
        val unpacked=unpack(p,archive,root)
        val records=unpacked.getAsJsonArray("files").map{it.asJsonObject}
        val explicit=p.has("entries")
        val compatible=if(explicit) records else records.filter{it.get("abi_compatible").asBoolean}
        val pkg=capString(p,"package")
        val base=if(explicit) compatible.firstOrNull() else
            baseEntry(compatible.map{it.get("entry").asString},pkg)?.let{n->compatible.first{it.get("entry").asString==n}}
        if(base==null)return unpacked.apply{addProperty("state","BASE_SELECTION_REQUIRED")}
        val parts=listOf(base)+compatible.filter{it!==base}
        val meta=inspect(File(root,base.get("name").asString))
        require(meta.get("package").asString==pkg){"APK package mismatch"}
        return obj("files" to parts,"apk" to meta,"state" to meta.get("state").asString)
    }
    fun installArchive(p:JsonObject,archive:File,root:File):JsonObject {
        val prepared=archiveParts(p,archive,root)
        if(!prepared.has("apk"))return prepared
        val parts=prepared.getAsJsonArray("files").map{File(root,it.asJsonObject.get("name").asString)}
        val result=com.mobilemcp.pro.NativePackageInstall.installSet(context,parts,capString(p,"package"),p.get("user_action")?.asBoolean==true)
        result.add("files",prepared.get("files"))
        return result
    }
    private fun installed(pkg: String): android.content.pm.PackageInfo? =
        try { context.packageManager.getPackageInfo(pkg,0) } catch(_:PackageManager.NameNotFoundException) { null }
    /** What a package of several files installs, read from its base. */
    fun inspectArchive(f: File): JsonObject = java.util.zip.ZipFile(f).use { zip ->
        val names = zip.entries().toList().filter { !it.isDirectory }.map { it.name }
        val parts = names.filter { it.endsWith(".apk",true) }
        val told = zip.getEntry("manifest.json")?.let { e -> runCatching { zip.getInputStream(e).reader().use { JsonParser.parseReader(it).asJsonObject } }.getOrNull()?.get("package_name")?.takeUnless { it.isJsonNull }?.asString }
        val about = obj("format" to f.name.substringAfterLast('.').lowercase(),"parts" to parts.size,"data_files" to names.count { it.endsWith(".obb",true) })
        val base = baseEntry(parts.filter { abiRank(it.substringAfterLast('/')) != Int.MAX_VALUE },told) ?: return about.apply { addProperty("package",told);addProperty("state","BASE_SELECTION_REQUIRED") }
        val temp = File.createTempFile("inspect-",".apk",context.cacheDir)
        try {
            zip.getInputStream(zip.getEntry(base)).use { input -> temp.outputStream().use { BridgeStreams.copy(input,it) } }
            inspect(temp).apply { for((k,v) in about.entrySet()) add(k,v) }
        } finally { temp.delete() }
    }
    fun inspect(f: File): JsonObject {
        val a = context.packageManager.getPackageArchiveInfo(f.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IllegalArgumentException("Invalid APK")
        val old = installed(a.packageName)
        val signers=a.signingInfo?.apkContentsSigners?.map{sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        }.orEmpty()
        val label=a.applicationInfo?.let{it.sourceDir=f.path;it.publicSourceDir=f.path;runCatching{it.loadLabel(context.packageManager).toString()}.getOrNull()}
        return obj("signer_sha256" to signers,"package" to a.packageName, "label" to label, "version_name" to a.versionName, "version_code" to a.longVersionCode,
            "installed_version_name" to old?.versionName, "installed_version_code" to old?.longVersionCode,
            "state" to when { old == null -> "NOT_VISIBLE_OR_NOT_INSTALLED"; a.longVersionCode > old.longVersionCode -> "UPDATE_AVAILABLE";
                a.longVersionCode == old.longVersionCode -> "SAME_VERSION"; else -> "OLDER_VERSION" })
    }
}
