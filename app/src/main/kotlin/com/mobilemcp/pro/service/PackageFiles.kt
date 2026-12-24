package com.mobilemcp.pro.service

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** The part of a package of several files that holds the app itself. */
internal fun baseEntry(names: List<String>, pkg: String?): String? =
    names.singleOrNull { n -> n.substringAfterLast('/').lowercase().let { it == "base.apk" || it == "base-master.apk" || pkg != null && it == pkg.lowercase() + ".apk" } } ?: names.singleOrNull()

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
