package com.mobilemcp.pro.service

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.net.URI
import java.net.URLDecoder

/** The part of a package of several files that holds the app itself. */
internal fun baseEntry(names: List<String>, pkg: String?): String? =
    names.singleOrNull { n -> n.substringAfterLast('/').lowercase().let { it == "base.apk" || it == "base-master.apk" || pkg != null && it == pkg.lowercase() + ".apk" } } ?: names.singleOrNull()

/** The name for a package from a link: the link's own, or one after its site. */
internal fun packageName(link: String): String {
    val last = link.substringBefore('#').substringBefore('?').substringAfterLast('/').let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
    return if (isPackageFile(last) && capValidFilename(last)) last else "goi-tu-" + (runCatching { URI(link).host }.getOrNull() ?: "link") + ".apk"
}

private val ABI = Regex("arm64[-_]v8a|armeabi[-_]v7a|x86[-_]64|x86|aarch64|arm64|armv7a?|armv8a?", RegexOption.IGNORE_CASE)
private val VERSION = Regex("[0-9]+(?:[._][0-9]+)*")
/** Finds the same file in later releases: the name stays, the numbers in it move, the kind of processor does not. */
internal fun assetPattern(name: String): String {
    fun plain(s: String): String { var at = 0; val out = StringBuilder(); for (m in VERSION.findAll(s)) { out.append(Regex.escape(s.substring(at, m.range.first))).append("[0-9]+(?:[._][0-9]+)*"); at = m.range.last + 1 }; return out.append(Regex.escape(s.substring(at))).toString() }
    var at = 0; val out = StringBuilder("^")
    for (m in ABI.findAll(name)) { out.append(plain(name.substring(at, m.range.first))).append(Regex.escape(m.value)); at = m.range.last + 1 }
    return out.append(plain(name.substring(at))).append("$").toString()
}

/** A link the owner pasted, with the https they left out. Null for words to search by. */
internal fun sourceLink(text: String): String? {
    val t = text.trim(); if (t.any { it.isWhitespace() }) return null
    if (t.startsWith("https://") || t.startsWith("http://")) return t.takeIf { runCatching { !URI(it).host.isNullOrEmpty() }.getOrDefault(false) }
    return if (Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+/.+").matches(t)) "https://$t" else null
}

/** The downloaded file of an app that is not in the phone yet. An update by itself installs only over an older version. */
internal fun firstInstall(update: JsonObject): String? = update["name"]?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { update["state"]?.asString == "NOT_VISIBLE_OR_NOT_INSTALLED" }

/** The versions a source offers, newest first. */
internal fun releaseRows(kind: String, data: JsonElement): List<JsonObject> {
    fun text(o: JsonObject, k: String) = o[k]?.takeUnless { it.isJsonNull }?.asString
    fun row(tag: String?, at: String?, pre: Boolean = false, title: String? = null, code: Long? = null) = JsonObject().apply { addProperty("tag", tag); addProperty("published_at", at); addProperty("prerelease", pre); addProperty("title", title); code?.let { addProperty("version_code", it) } }
    return when (kind) {
        "fdroid", "izzyondroid" -> data.asJsonObject.getAsJsonArray("packages").map { it.asJsonObject }.sortedByDescending { it["versionCode"].asLong }.map { row(text(it, "versionName"), null, code = it["versionCode"].asLong) }
        else -> data.asJsonArray.map { it.asJsonObject }.filter { text(it, "tag_name") != null && it["draft"]?.asBoolean != true }
            .map { row(text(it, "tag_name"), text(it, "published_at") ?: text(it, "released_at"), it["prerelease"]?.asBoolean == true, text(it, "name")) }
    }
}

/** After a look at the source: there is nothing newer to download, or nothing this app may install. */
internal fun settled(check: JsonObject): Boolean {
    fun text(k: String) = check[k]?.takeUnless { it.isJsonNull }?.asString
    return text("state") in setOf("SAME_VERSION", "OLDER_VERSION", "TRACK_ONLY", "DISABLED", "NOT_VISIBLE_OR_NOT_INSTALLED") ||
        text("state") == "APK_INSPECTION_REQUIRED" && text("latest_version_normalized") != null && text("latest_version_normalized") == text("installed_version_normalized")
}
