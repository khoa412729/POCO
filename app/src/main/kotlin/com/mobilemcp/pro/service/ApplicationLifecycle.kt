package com.mobilemcp.pro.service

import android.content.Context
import android.content.pm.PackageManager
import com.google.gson.*
import java.io.File
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.service.ReleaseHttp.table
import java.net.URL
import java.security.MessageDigest

/** Release discovery and APK staging, independent of the UI and installer backend. */
internal class ApplicationLifecycle(private val context: Context) {
    private val gson = Gson()
    private val prefs = context.getSharedPreferences("application_lifecycle", Context.MODE_PRIVATE)
    private fun obj(vararg v: Pair<String, Any?>) = gson.toJsonTree(v.toMap()).asJsonObject
    private val health = ReleaseHealth(context)
    private fun str(p:JsonObject,key:String)=p.get(key)?.takeUnless{it.isJsonNull}?.asString
    private fun normalized(value:String?,p:JsonObject):String? {
        if(value==null)return null
        val pattern=str(p,"version_regex")?.takeIf{it.isNotBlank()}
        if(pattern!=null){
            val match=Regex(pattern).find(value)
            return match?.groups?.get(if(match.groupValues.size>1)1 else 0)?.value ?: value
        }
        return value.trim().replace(Regex("^[vV](?=[0-9])"),"")
    }
    private fun asset(name: String, url: String, size: Long? = null, digest: String? = null) =
        obj("name" to name, "url" to url, "size" to size, "digest" to digest)
    private fun supported(name: String) = isPackageFile(name)
    private fun noRelease(tag: String?, why: String = "This source has no release") =
        Refusal(FailureCode.NO_RELEASE,if(tag==null)"source" else "tag",if(tag==null)why else "This source has no release named $tag")
    /** A site answers "not found" both for a missing project and for one without releases. */
    private fun releaseOf(project: String, path: String, tag: String?, none: String = "This source has no release"): JsonElement {
        val type=if(project.startsWith("https://api.github.com/"))"application/vnd.github+json" else null
        try { return ReleaseHttp.json(project+path,type) }
        catch(e:Refusal) {
            if(e.code!=FailureCode.SOURCE_NOT_FOUND)throw e
            table(project,type)
            throw noRelease(tag,none)
        }
    }
    private fun failure(pkg: String, e: Exception) = obj("package" to pkg,"error" to (e.message?:e.javaClass.simpleName),"code" to (e as? Refusal)?.code?.name)
    private fun abiRank(name: String): Int {
        val n = name.lowercase().replace('_','-')
        val known = listOf("arm64-v8a","armeabi-v7a","x86-64","x86","aarch64","arm64","armv7")
        val found = known.firstOrNull { Regex("(^|[^a-z0-9])"+it+"([^a-z0-9]|$)").containsMatchIn(n) }
        val normalized = when(found) {"aarch64","arm64" -> "arm64-v8a"; "armv7" -> "armeabi-v7a"; "x86-64" -> "x86_64"; else -> found}
        if(normalized == null) return android.os.Build.SUPPORTED_ABIS.size
        val i = android.os.Build.SUPPORTED_ABIS.indexOf(normalized)
        return if(i < 0) Int.MAX_VALUE else i
    }
    fun select(p: JsonObject): JsonObject {
        val r = release(p)
        val assets = r.getAsJsonArray("assets").map { it.asJsonObject }
        val ranked = assets.filter { abiRank(it.get("name").asString) != Int.MAX_VALUE }
            .sortedBy { abiRank(it.get("name").asString) }
        val requested = p.get("asset_name")?.takeUnless{it.isJsonNull}?.asString
        val preferred = if(requested != null) ranked.filter{it.get("name").asString == requested} else
            ranked.filter { abiRank(it.get("name").asString) == ranked.firstOrNull()?.let { a -> abiRank(a.get("name").asString) } }
        return obj("release" to r, "compatible_assets" to ranked,
            "selected" to preferred.singleOrNull(), "state" to when { preferred.isEmpty() -> "NO_MATCH"; preferred.size == 1 -> "SELECTED"; else -> "MULTIPLE_MATCHES" })
    }
    fun prepare(p: JsonObject, root: File): JsonObject {
        val pkg = capString(p,"package")
        val entry = prefs.getString(pkg,null)?.let{JsonParser.parseString(it).asJsonObject}
            ?: throw StateMismatch("package","Source not tracked")
        val args = entry.deepCopy()
        for(key in listOf("asset_name","tag","asset_regex")) if(p.has(key)) args.add(key,p.get(key))
        if(args.get("track_only")?.asBoolean==true) return check(args)
        val selected = try{select(args)}catch(e:Exception){health.record(pkg,null,e);throw e}
        selected.getAsJsonObject("release")?.let{health.record(pkg,it,null)}
        val a = selected.get("selected")?.takeUnless{it.isJsonNull}?.asJsonObject ?: return selected
        val r = selected.getAsJsonObject("release")
        val digest = str(a,"digest")?.removePrefix("sha256:")?.lowercase()
        val code = r.get("version_code")?.takeUnless{it.isJsonNull}?.asLong
        // A tag alone can be moved to a new build; its date and size then differ.
        val version = (code?.toString() ?: str(r,"tag"))?.let{listOfNotNull(it,str(r,"published_at"),str(a,"size")).joinToString("|")}
        val given = p.get("name")?.asString
        val name = given ?: preparedName(a.get("name").asString,a.get("url").asString,digest,version)
        require(capValidFilename(name))
        val dest = File(root,name)
        val d = obj("url" to a.get("url").asString,"sha256" to digest,"package" to pkg)
        if(dest.isFile && digest != null && sha256(dest) == digest.removePrefix("sha256:")) {
            val meta = if(name.endsWith(".apk",true)) inspect(dest) else obj("format" to name.substringAfterLast('.'))
            require(!meta.has("package") || meta.get("package").asString == pkg) { "APK package mismatch" }
            return obj("release" to selected.get("release"),"name" to name,"sha256" to digest,"size" to dest.length(),"apk" to meta,"reused" to true)
        }
        if(dest.isFile && digest == null && given == null && version != null) {
            val meta = runCatching{inspect(dest)}.getOrNull()
            if(meta != null && samePackage(meta,pkg,code))
                return obj("release" to r,"name" to name,"sha256" to sha256(dest),"size" to dest.length(),"apk" to meta,"reused" to true)
        }
        val result = download(d,dest,replace = given == null)
        result.add("release",selected.get("release"))
        return result
    }
    private fun sha256(f:File)=BridgeStreams.hash(f)
    fun unpack(p: JsonObject, archive: File, root: File, internalParts:Boolean=false): JsonObject {
        val prefix = if(internalParts)null else capName(p,"prefix")
        val created = mutableListOf<File>()
        val records = mutableListOf<JsonObject>()
        try {
            java.util.zip.ZipFile(archive).use { zip ->
                val selected = p.getAsJsonArray("entries")?.map{it.asString}
                val all = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(".apk",true) }
                val entries = if(selected==null) all else selected.map { name -> all.single { it.name==name } }
                require(entries.isNotEmpty()) { "No APK entries" }
                for((i,e) in entries.withIndex()) {
                    val name=prefix?.let { it+"-"+i+"-"+e.name.substringAfterLast('/') }
                    if(name!=null)require(capValidFilename(name))
                    val part=zip.getInputStream(e).use { BridgeStreams.part(it,root,name,e.size) }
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
        val unpacked=unpack(p,archive,root,true)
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
        val result=when(p.get("backend")?.asString){ "adb"->AdbPackageInstaller.install(context,parts,capString(p,"package")); "embedded","shizuku"->EmbeddedInstaller.install(context,parts,capString(p,"package")); else->com.mobilemcp.pro.NativePackageInstall.installSet(context,parts,capString(p,"package"),p.get("user_action")?.asBoolean==true) }
        result.add("files",prepared.get("files"))
        return result
    }
    private fun filtered(p: JsonObject, assets: List<JsonObject>): List<JsonObject> {
        val regex = p.get("asset_regex")?.takeUnless { it.isJsonNull }?.asString?.let(::Regex)
        return assets.filter { a -> supported(a.get("name").asString) &&
            (regex == null || regex.containsMatchIn(a.get("name").asString)) }
    }
    private fun installedMetadata(p: JsonObject): JsonObject {
        val pkg = capString(p,"package")
        val old = installed(pkg)
        return obj("package" to pkg, "installed_version_name" to old?.versionName,
            "installed_version_code" to old?.longVersionCode, "visible" to (old != null))
    }
    private fun kindOf(p: JsonObject, u: android.net.Uri): String {
        return str(p,"source_type") ?: when {
            supported(u.lastPathSegment ?: "") -> "direct"
            u.host.equals("github.com",true) -> "github"
            u.host.equals("gitlab.com",true) -> "gitlab"
            u.host.equals("codeberg.org",true) -> "forgejo"
            u.host.equals("f-droid.org",true) -> "fdroid"
            u.host in listOf("apt.izzysoft.de","android.izzysoft.de") -> "izzyondroid"
            u.host.equals("git.sr.ht",true) -> "sourcehut"
            u.lastPathSegment=="index-v2.json" -> "fdroidrepo"
            else -> "html"
        }
    }
    /** The versions a source offers, for someone to choose from; `tag` then names the one to prepare. */
    fun versions(p: JsonObject): JsonObject {
        val entry = str(p,"package")?.let{prefs.getString(it,null)}?.let{JsonParser.parseString(it).asJsonObject}
        val source = (str(p,"source") ?: entry?.let{str(it,"source")} ?: throw InvalidArgument("source")).trim()
        val u = android.net.Uri.parse(source)
        val kind = if(p.has("source") || entry==null)kindOf(p,u) else kindOf(entry,u)
        val path = u.pathSegments
        val rows = when(kind) {
            "github" -> releaseOf("https://api.github.com/repos/"+path.take(2).joinToString("/"),"/releases?per_page=30",null)
            "forgejo" -> releaseOf("${u.scheme}://${u.authority}/api/v1/repos/"+path.take(2).joinToString("/"),"/releases?limit=30",null)
            "gitlab" -> releaseOf("${u.scheme}://${u.authority}/api/v4/projects/"+android.net.Uri.encode(path.takeWhile{it!="-"}.joinToString("/")),"/releases?per_page=30",null)
            "fdroid","izzyondroid" -> table(fdroidApi(kind)+android.net.Uri.encode(str(p,"package") ?: path.lastOrNull() ?: throw InvalidArgument("package")))
            else -> throw Refusal(FailureCode.NO_RELEASE,"source","This source does not list its versions")
        }
        return obj("source" to source,"source_type" to kind,"versions" to releaseRows(kind,rows))
    }
    private fun fdroidApi(kind: String) = if(kind=="izzyondroid")"https://apt.izzysoft.de/fdroid/api/v1/packages/" else "https://f-droid.org/api/v1/packages/"
    fun release(p: JsonObject): JsonObject {
        val source = capString(p,"source").trim()
        val u = android.net.Uri.parse(source)
        val kind = kindOf(p,u)
        return when(kind) {
            "github" -> github(p)
            "direct" -> obj("source" to source, "source_type" to kind, "tag" to null,
                "assets" to filtered(p,listOf(asset(u.lastPathSegment ?: "app.apk",source))))
            "forgejo" -> {
                val repo=u.pathSegments.take(2).joinToString("/")
                require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))
                val tag=p.get("tag")?.takeUnless{it.isJsonNull}?.asString
                // The site's own "latest" leaves prereleases out.
                val early=tag==null && p.get("prerelease")?.asBoolean==true
                val found=releaseOf("${u.scheme}://${u.authority}/api/v1/repos/$repo",
                    "/releases"+if(early) "?limit=1" else if(tag==null) "/latest" else "/tags/"+android.net.Uri.encode(tag),tag)
                val r=(if(early) found.asJsonArray.firstOrNull() ?: throw noRelease(null) else found).asJsonObject
                val assets=r.getAsJsonArray("assets").map{it.asJsonObject}.map{a ->
                    asset(a.get("name").asString,a.get("browser_download_url").asString,a.get("size")?.asLong)
                }
                obj("source" to source,"source_type" to kind,"tag" to r.get("tag_name").asString,
                    "published_at" to r.get("published_at"),"prerelease" to r.get("prerelease"),"assets" to filtered(p,assets))
            }
            "html" -> {
                val pair=ReleaseHttp.read(source) { conn -> conn.inputStream.bufferedReader().use{it.readText()} to conn.url }
                val links=android.text.Html.fromHtml(pair.first,android.text.Html.FROM_HTML_MODE_LEGACY)
                val assets=links.getSpans(0,links.length,android.text.style.URLSpan::class.java).mapNotNull{span ->
                    try {
                        val link=URL(pair.second,span.url)
                        if(link.protocol !in listOf("http","https"))null else asset(android.net.Uri.parse(link.toString()).lastPathSegment ?: "",link.toString())
                    } catch(_:Exception){null}
                }.distinctBy{it.get("url").asString}
                obj("source" to source,"source_type" to kind,"assets" to filtered(p,assets))
            }
            "gitlab" -> {
                val project = u.pathSegments.takeWhile { it != "-" }.joinToString("/")
                require(project.isNotBlank())
                val tag = p.get("tag")?.takeUnless{it.isJsonNull}?.asString
                val site = "${u.scheme}://${u.authority}"
                val endpoint = "$site/api/v4/projects/${android.net.Uri.encode(project)}"
                val result = releaseOf(endpoint,"/releases" + if(tag == null) "/permalink/latest" else "/"+android.net.Uri.encode(tag),tag).asJsonObject
                val links = result.getAsJsonObject("assets").getAsJsonArray("links")
                val assets = links.map { x -> x.asJsonObject }.map { x ->
                    val url = x.get("direct_asset_url")?.asString ?: x.get("url").asString
                    val name = x.get("name").asString.let { if(supported(it)) it else android.net.Uri.parse(url).lastPathSegment ?: it }
                    asset(name,url)
                }.filter { supported(str(it,"name").orEmpty()) }.ifEmpty {
                    // Some projects attach the app to the release's text instead.
                    val text = str(result,"description").orEmpty()
                    if(linkedPackages(text,site,"0").isEmpty()) emptyList()
                    else linkedPackages(text,site,table(endpoint).get("id").asString).map { (name,url) -> asset(name,url) }
                }
                obj("source" to source,"source_type" to kind,"tag" to result.get("tag_name").asString,
                    "published_at" to result.get("released_at"),"assets" to filtered(p,assets))
            }
            "jenkins" -> {
                val job=source.trimEnd('/').substringBefore("/lastSuccessfulBuild")
                val build=job+"/lastSuccessfulBuild"
                val data=table(build+"/api/json")
                val rows=data.getAsJsonArray("artifacts")?.map{it.asJsonObject}.orEmpty()
                val assets=rows.mapNotNull{row->
                    val path=str(row,"relativePath")?:return@mapNotNull null
                    val name=str(row,"fileName")?:path.substringAfterLast('/')
                    asset(name,build+"/artifact/"+path.split('/').joinToString("/"){android.net.Uri.encode(it)})
                }
                obj("source" to job,"source_type" to kind,"tag" to data.get("number")?.asString,
                    "published_at" to data.get("timestamp")?.asLong?.let{java.time.Instant.ofEpochMilli(it).toString()},
                    "assets" to filtered(p,assets))
            }
            "sourcehut" -> {
                val repo=u.pathSegments.take(2).joinToString("/")
                val base="https://git.sr.ht/"+repo
                val parser=android.util.Xml.newPullParser()
                parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
                var title:String?=null
                var page:String?=null
                var date:String?=null
                ReleaseHttp.read(base+"/refs/rss.xml") { conn ->
                    conn.inputStream.use{input->
                        parser.setInput(input,null)
                        var inItem=false
                        while(parser.eventType!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
                            RequestDeadline.checkTime()
                            if(parser.eventType==org.xmlpull.v1.XmlPullParser.START_TAG){
                                when(parser.name){
                                    "item"->inItem=true
                                    "title"->if(inItem)title=parser.nextText()
                                    "guid"->if(inItem)page=parser.nextText()
                                    "pubDate"->if(inItem)date=parser.nextText()
                                }
                            }
                            if(parser.eventType==org.xmlpull.v1.XmlPullParser.END_TAG && parser.name=="item")break
                            parser.next()
                        }
                    }
                }
                val releaseUrl=page?.trim()?:throw noRelease(null)
                require(releaseUrl.startsWith(base+"/refs/")){"Unexpected release URL"}
                val html=release(p.deepCopy().apply{addProperty("source",releaseUrl);addProperty("source_type","html")})
                html.addProperty("source",base);html.addProperty("source_type",kind);html.addProperty("tag",title?.trim())
                html.addProperty("release_url",releaseUrl)
                date?.let{try{html.addProperty("published_at",java.time.ZonedDateTime.parse(it,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toString())}catch(_:Exception){}}
                html
            }
            "fdroidrepo" -> {
                val pkg=capString(p,"package")
                val index=if(source.endsWith("/index-v2.json"))source else source.trimEnd('/')+"/index-v2.json"
                val base=index.substringBeforeLast('/')
                val data=table(index)
                val versions=data.getAsJsonObject("packages")?.getAsJsonObject(pkg)?.getAsJsonObject("versions")?:throw Refusal(FailureCode.SOURCE_NOT_FOUND,"package","$pkg is not in this repository's index")
                val candidates=versions.entrySet().mapNotNull{(hash,value)->
                    val v=value.asJsonObject
                    val m=v.getAsJsonObject("manifest")?:return@mapNotNull null
                    val f=v.getAsJsonObject("file")?:return@mapNotNull null
                    val name=str(f,"name")?.trimStart('/')?:return@mapNotNull null
                    val code=m.get("versionCode")?.asLong?:return@mapNotNull null
                    val abis=m.getAsJsonArray("nativecode")?.map{it.asString}.orEmpty()
                    val min=m.getAsJsonObject("usesSdk")?.get("minSdkVersion")?.asInt?:0
                    if((abis.isNotEmpty() && abis.none{it in android.os.Build.SUPPORTED_ABIS}) || min>android.os.Build.VERSION.SDK_INT)return@mapNotNull null
                    obj("version_code" to code,"version" to str(m,"versionName"),"asset" to asset(name.substringAfterLast('/'),base+"/"+name,f.get("size")?.asLong,str(f,"sha256")?:hash))
                }.sortedByDescending{it.get("version_code").asLong}
                val chosen=candidates.firstOrNull{filtered(p,listOf(it.getAsJsonObject("asset"))).isNotEmpty()}?:throw noRelease(null,"This repository has no APK of $pkg for this phone")
                obj("source" to source,"source_type" to kind,"tag" to str(chosen,"version"),"version_code" to chosen.get("version_code"),
                    "assets" to listOf(chosen.getAsJsonObject("asset")))
            }
            "fdroid","izzyondroid" -> {
                val pkg = p.get("package")?.takeUnless{it.isJsonNull}?.asString ?: u.lastPathSegment ?: throw InvalidArgument("package")
                val data = table(fdroidApi(kind)+android.net.Uri.encode(pkg))
                val versions = data.getAsJsonArray("packages").map { it.asJsonObject }
                val tag = str(p,"tag")
                val v = (if(tag!=null) versions.firstOrNull { it.get("versionName").asString==tag } else
                    versions.firstOrNull { it.get("versionCode").asLong == data.get("suggestedVersionCode")?.asLong }
                    ?: versions.maxByOrNull { it.get("versionCode").asLong }) ?: throw noRelease(tag)
                val code = v.get("versionCode").asLong
                val name = "${pkg}_${code}.apk"
                obj("source" to source,"source_type" to kind,"tag" to v.get("versionName").asString,
                    "version_code" to code,"assets" to filtered(p,listOf(asset(name,(if(kind=="izzyondroid")"https://android.izzysoft.de/frepo/" else "https://f-droid.org/repo/")+name))))
            }
            else -> throw InvalidArgument("source_type")
        }
    }
    fun check(p: JsonObject): JsonObject {
        val pkg = capString(p,"package")
        val entry = prefs.getString(pkg,null)?.let { JsonParser.parseString(it).asJsonObject }
            ?: throw StateMismatch("package","Source not tracked")
        val args=entry.deepCopy().apply{for((k,v) in p.entrySet())add(k,v)}
        val m = installedMetadata(entry)
        if(args.get("disabled")?.asBoolean==true)return m.apply{addProperty("state","DISABLED")}
        val r=try{release(args)}catch(e:Exception){health.record(pkg,null,e);throw e}
        val previousTag=health.previousTag(pkg)
        health.record(pkg,r,null)
        val latest=normalized(str(r,"tag"),args)
        val current=normalized(str(m,"installed_version_name"),args)
        m.addProperty("latest_version_normalized",latest)
        m.addProperty("installed_version_normalized",current)
        if(args.get("track_only")?.asBoolean==true){
            m.add("release",r)
            m.addProperty("state","TRACK_ONLY")
            m.addProperty("previous_observed_tag",previousTag)
            m.addProperty("version_label_changed",previousTag!=null && latest!=null && latest!=normalized(previousTag,args))
            m.addProperty("first_observation",previousTag==null)
            return m
        }
        val code = r.get("version_code")?.takeUnless{it.isJsonNull}?.asLong
        val old = m.get("installed_version_code")?.takeUnless{it.isJsonNull}?.asLong
        m.add("release",r)
        m.addProperty("state", when {
            old == null -> "NOT_VISIBLE_OR_NOT_INSTALLED"
            code == null -> "APK_INSPECTION_REQUIRED"
            code > old -> "UPDATE_AVAILABLE"
            code == old -> "SAME_VERSION"
            else -> "OLDER_VERSION"
        })
        return m
    }
    fun checkAll():JsonObject{
        val packages=prefs.all.keys.sorted()
        if(packages.isEmpty())return obj("results" to emptyList<JsonObject>())
        val pool=java.util.concurrent.Executors.newFixedThreadPool(minOf(4,packages.size))
        return try{
            val end=RequestDeadline.value()
            val tasks=packages.map{pkg->pool.submit<JsonObject>{
                try{RequestDeadline.run(end){check(obj("package" to pkg))}}catch(e:InterruptedException){throw e}catch(e:Exception){failure(pkg,e)}
            }}
            obj("results" to tasks.map{it.get()})
        }finally{pool.shutdownNow()}
    }
    fun reconcile(p: JsonObject, root: File, install: Boolean = false): JsonObject {
        val pkg = capString(p,"package")
        val entry = prefs.getString(pkg,null)?.let{JsonParser.parseString(it).asJsonObject}
            ?: throw StateMismatch("package","Source not tracked")
        val args = entry.deepCopy().apply{for((k,v) in p.entrySet())add(k,v)}
        if(args.get("disabled")?.asBoolean==true || args.get("track_only")?.asBoolean==true)return check(args)
        val backend = args.get("backend")?.takeUnless{it.isJsonNull}?.asString ?: "stock"
        val prepared = prepare(args,root).apply{
            addProperty("effective_backend",backend)
            addProperty("update_requested",install)
        }
        var meta = prepared.getAsJsonObject("apk") ?: return prepared
        var parts = listOf(File(root,prepared.get("name").asString))
        if(!meta.has("package")) {
            val unpacked=archiveParts(args,parts.first(),root)
            prepared.add("archive_parts",unpacked)
            meta=unpacked.getAsJsonObject("apk") ?: return prepared.apply{add("state",unpacked.get("state"))}
            prepared.add("apk",meta)
            parts=unpacked.getAsJsonArray("files").map{File(root,it.asJsonObject.get("name").asString)}
        }
        val state=meta.get("state").asString
        prepared.addProperty("state",state)
        if(install && state=="UPDATE_AVAILABLE") {
            val pending=com.mobilemcp.pro.NativePackageInstall.pending(context,pkg)
            val receipt=pending ?: when(backend){ "adb"->AdbPackageInstaller.install(context,parts,pkg); "embedded","shizuku"->EmbeddedInstaller.install(context,parts,pkg); else->com.mobilemcp.pro.NativePackageInstall.installSet(context,parts,pkg,args.get("user_action")?.asBoolean==true) }
            prepared.add("installation",receipt)
            receipt.get("install_state")?.let{prepared.add("install_state",it)}
            receipt.get("outcome_verified")?.let{prepared.add("outcome_verified",it)}
        }
        return prepared
    }
    /** Without [deep] only an app that installs by itself is downloaded, and only when the source has something newer. */
    fun reconcileAll(root: File, install: Boolean = false, deep: Boolean = true): JsonObject = obj("results" to prefs.all.keys.sorted().map { pkg ->
        try {
            val entry = JsonParser.parseString(prefs.getString(pkg,"{}")).asJsonObject
            val auto = install && entry.get("auto_update")?.asBoolean == true
            if(deep) reconcile(entry,root,auto) else {
                val seen = check(obj("package" to pkg))
                if(auto && !settled(seen)) reconcile(entry,root,true).let { done ->
                    for(key in listOf("state","install_state","outcome_verified","name")) done.get(key)?.let{seen.add(key,it)}
                }
                seen
            }
        } catch(e:InterruptedException) { throw e } catch(e:Exception) { failure(pkg,e) }
    })
    private fun github(p: JsonObject): JsonObject {
        val source = capString(p,"source").trim().trimEnd('/')
        val u = android.net.Uri.parse(source)
        val parts = u.pathSegments
        require(u.scheme == "https" && u.host.equals("github.com", true) && parts.size >= 2)
        val repo = parts.take(2).joinToString("/")
        require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))
        val tag = p.get("tag")?.takeUnless{it.isJsonNull}?.asString
        val prerelease = p.get("prerelease")?.asBoolean == true
        val titleFilter=str(p,"release_title_regex")?.takeIf{it.isNotBlank()}?.let(::Regex)
        val notesFilter=str(p,"release_notes_regex")?.takeIf{it.isNotBlank()}?.let(::Regex)
        val listNeeded=prerelease || titleFilter!=null || notesFilter!=null
        val suffix = if(tag != null) "/tags/" + android.net.Uri.encode(tag) else if(listNeeded) "?per_page=30" else "/latest"
        val api = "https://api.github.com/repos/$repo"
        val raw = releaseOf(api,"/releases$suffix",tag,"This source has no release; prereleases are left out unless asked for")
        val rows=if(raw.isJsonArray)raw.asJsonArray.map{it.asJsonObject} else listOf(raw.asJsonObject)
        val eligible=rows.filter{row->
            row.get("draft")?.asBoolean!=true &&
            (prerelease || tag!=null || row.get("prerelease")?.asBoolean!=true) &&
            (titleFilter==null || titleFilter.containsMatchIn(str(row,"name")?:str(row,"tag_name")?:"")) &&
            (notesFilter==null || notesFilter.containsMatchIn(str(row,"body")?:""))
        }
        val r=eligible.firstOrNull()?:throw noRelease(null,if(rows.isEmpty())"This source has no release" else "No release of this source matches the filters")
        val assets = r.getAsJsonArray("assets").map { it.asJsonObject }.filter { supported(it.get("name").asString) }
        val pattern = p.get("asset_regex")?.takeUnless{it.isJsonNull}?.asString?.let(::Regex)
        val candidates = assets.filter { pattern == null || pattern.containsMatchIn(it.get("name").asString) }
        val canonical=str(r,"html_url")?.substringBefore("/releases/")?: "https://github.com/$repo"
        val repoMetadata=if(p.get("repo_metadata")?.asBoolean==true)table(api) else null
        return obj("source" to canonical,"source_type" to "github","requested_source" to "https://github.com/$repo",
            "repository_renamed" to !canonical.equals("https://github.com/$repo",true),
            "archived" to repoMetadata?.get("archived"), "tag" to r.get("tag_name").asString,
            "published_at" to r.get("published_at"), "prerelease" to r.get("prerelease"),
            "release_title" to r.get("name"),"changelog" to r.get("body"),"release_url" to r.get("html_url"),
            "normalized_version" to normalized(str(r,"tag_name"),p),"filtered_release_count" to (rows.size-eligible.size),
            "abis" to android.os.Build.SUPPORTED_ABIS.toList(),
            "assets" to candidates.map { a -> obj("name" to a.get("name").asString,
                "url" to a.get("browser_download_url").asString, "size" to a.get("size").asLong,
                "digest" to a.get("digest")) })
    }
    private fun installed(pkg: String): android.content.pm.PackageInfo? =
        try { context.packageManager.getPackageInfo(pkg,0) } catch(_:PackageManager.NameNotFoundException) { null }
    /** What a package of several files installs, read from its base. */
    fun inspectArchive(f: File): JsonObject = java.util.zip.ZipFile(f).use { zip ->
        val names = zip.entries().toList().filter { !it.isDirectory }.map { it.name }
        val parts = names.filter { it.endsWith(".apk",true) }
        val told = zip.getEntry("manifest.json")?.let { e -> runCatching { zip.getInputStream(e).reader().use { JsonParser.parseReader(it).asJsonObject } }.getOrNull()?.let { str(it,"package_name") } }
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
    fun download(p: JsonObject, destination: File, replace: Boolean = false): JsonObject {
        val url = capString(p,"url")
        val expected = p.get("sha256")?.takeUnless{it.isJsonNull}?.asString?.removePrefix("sha256:")?.lowercase()
        val pkg = p.get("package")?.takeUnless{it.isJsonNull}?.asString
        val tmp = File.createTempFile("release-", ".part", destination.parentFile!!)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            ReleaseHttp.read(url) { conn ->
                conn.inputStream.use { input -> tmp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    while (true) { RequestDeadline.checkTime(); val n = input.read(buffer); if(n < 0) break; digest.update(buffer,0,n); out.write(buffer,0,n) }
                } }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(expected == null || expected == sha) { "APK checksum mismatch" }
            val metadata = if(destination.name.endsWith(".apk",true)) inspect(tmp) else {
                require(supported(destination.name))
                java.util.zip.ZipFile(tmp).use { z -> require(z.entries().toList().any { !it.isDirectory && it.name.endsWith(".apk",true) }) }
                obj("format" to destination.name.substringAfterLast('.'),"package_validation" to "REQUIRES_UNPACK")
            }
            require(!metadata.has("package") || pkg == null || pkg == metadata.get("package").asString) { "APK package mismatch" }
            needState(replace || !destination.exists(),"name","A file already has this name")
            RequestDeadline.checkTime()
            check(tmp.renameTo(destination))
            return obj("name" to destination.name, "sha256" to sha, "size" to destination.length(),
                "source_url" to url, "apk" to metadata)
        } finally { tmp.delete() }
    }
    fun importSources(payload:JsonElement):JsonObject {
        val apps=if(payload.isJsonArray)payload.asJsonArray else {
            val o=payload.asJsonObject
            o.getAsJsonArray("apps")?:JsonArray().apply{add(o.getAsJsonObject("config")?:o)}
        }
        val results=apps.map { x ->
            try {
                val a=x.asJsonObject
                val pkg=(a.get("package")?:a.get("id")).asString
                val url=(a.get("source")?:a.get("url")).asString
                val args=obj("package" to pkg,"source" to url)
                val u=URL(url)
                require(u.protocol in listOf("http","https"))
                val raw=a.get("additionalSettings")
                val settings=when {
                    raw==null || raw.isJsonNull -> JsonObject()
                    raw.isJsonObject -> raw.asJsonObject
                    else -> JsonParser.parseString(raw.asString).asJsonObject
                }
                for(k in listOf("source_type","asset_regex","asset_name","tag","prerelease","entries","backend","auto_update","user_action","track_only","disabled","version_regex","release_title_regex","release_notes_regex","repo_metadata","name","author","categories","pinned"))if(a.has(k))args.add(k,a.get(k))
                if(settings.get("includePrereleases")?.asBoolean==true)args.addProperty("prerelease",true)
                settings.get("apkFilterRegEx")?.takeUnless{it.isJsonNull}?.asString?.takeIf{it.isNotBlank()}?.let{args.addProperty("asset_regex",it)}
                if(settings.get("directAPKLink")?.asBoolean==true)args.addProperty("source_type","direct")
                for((src,dst) in listOf("trackOnly" to "track_only","versionExtractionRegEx" to "version_regex","filterReleaseTitlesByRegEx" to "release_title_regex","filterReleaseNotesByRegEx" to "release_notes_regex","checkRepoRename" to "repo_metadata")){
                    settings.get(src)?.takeUnless{it.isJsonNull}?.let{args.add(dst,it)}
                }
                val entry=track(args)
                obj("package" to pkg,"imported" to true,"entry" to entry)
            }catch(e:Exception){obj("imported" to false,"error" to (e.message?:e.javaClass.simpleName))}
        }
        return obj("results" to results)
    }
    fun searchSources(p:JsonObject):JsonObject{
        val q=capString(p,"query").trim()
        needArgument(q.isNotEmpty(),"query")
        val data=table("https://api.github.com/search/repositories?q="+android.net.Uri.encode(q)+"&sort=stars&order=desc&per_page=20")
        return obj("query" to q,"results" to data.getAsJsonArray("items").map{it.asJsonObject}.map{
            obj("source" to str(it,"html_url"),"name" to str(it,"full_name"),"description" to str(it,"description"),
                "stars" to it.get("stargazers_count"),"archived" to it.get("archived"),"pushed_at" to it.get("pushed_at"))
        })
    }
    fun communityConfig(p:JsonObject):JsonObject{
        val pkg=capString(p,"package")
        needArgument(pkg.matches(Regex("[A-Za-z0-9_.]+")),"package")
        val base="https://raw.githubusercontent.com/ImranR98/apps.obtainium.imranr.dev/main/public/data/apps/"
        for(kind in listOf("simple","complex")){
            val data=try{ReleaseHttp.json(base+kind+"/"+pkg+".json")}
                catch(e:Refusal){if(e.code==FailureCode.SOURCE_NOT_FOUND)continue;throw e}
            return obj("package" to pkg,"state" to "FOUND","kind" to kind,"community_config" to data)
        }
        return obj("package" to pkg,"state" to "NOT_FOUND")
    }
    fun updateHealth(p:JsonObject)=health.report(p,prefs.all.keys)
    fun exportSources():JsonObject=obj("schema" to "droidpilot-lifecycle-1","apps" to tracked().get("sources"))
    fun track(p: JsonObject): JsonObject {
        val pkg = capString(p,"package")
        val source = capString(p,"source")
        val entry = p.deepCopy().apply { remove("op"); addProperty("package",pkg); addProperty("source",source) }
        check(prefs.edit().putString(pkg, entry.toString()).commit())
        return entry
    }
    fun tracked(): JsonObject = obj("sources" to prefs.all.values.mapNotNull {
        (it as? String)?.let { s -> JsonParser.parseString(s) }
    })
    fun untrack(p: JsonObject): JsonObject = obj("removed" to prefs.edit().remove(capString(p,"package")).commit())
}
