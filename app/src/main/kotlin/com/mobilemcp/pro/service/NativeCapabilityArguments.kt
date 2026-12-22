package com.mobilemcp.pro.service

import com.google.gson.JsonObject

/** Existing capability input validation. Storage scope and permission checks remain at use sites. */
internal fun capValidFilename(n:String)=n.isNotBlank() && n!="." && n!=".." &&
    '/' !in n && 92.toChar() !in n && n.none{it.isISOControl()} && n.toByteArray(Charsets.UTF_8).size<=255
private val sha=Regex("[0-9a-f]{64}")
internal val capTransferPattern=Regex("[a-f0-9]{32}")
private fun given(p:JsonObject,k:String)=p.get(k)?.takeIf{it.isJsonPrimitive}?.asJsonPrimitive
private fun <T> T?.orWrong(k:String):T & Any=this?:throw InvalidArgument(k)
internal fun capString(p:JsonObject,k:String):String=given(p,k)?.takeIf{it.isString}?.asString.orWrong(k)
internal fun capLong(p:JsonObject,k:String):Long=given(p,k)?.takeIf{it.isNumber}?.asString?.toLongOrNull().orWrong(k)
internal fun capNumber(p:JsonObject,k:String):Double=given(p,k)?.asString?.toDoubleOrNull().orWrong(k)
internal fun capBoolean(p:JsonObject,k:String):Boolean=given(p,k)?.takeIf{it.isBoolean}?.asBoolean.orWrong(k)
internal fun capName(p:JsonObject,k:String="name")=capString(p,k).takeIf(::capValidFilename).orWrong(k)
internal fun capDigest(p:JsonObject,k:String="sha256")=capString(p,k).takeIf(sha::matches).orWrong(k)
internal fun capTransferId(p:JsonObject)=capString(p,"transfer_id").takeIf(capTransferPattern::matches).orWrong("transfer_id")
internal fun capFiles(p:JsonObject)=runCatching{p.getAsJsonArray("files").map{it.asJsonObject}}.getOrNull().orWrong("files")
internal fun needArgument(ok:Boolean,k:String){if(!ok)throw InvalidArgument(k)}
internal fun needState(ok:Boolean,k:String,message:String){if(!ok)throw StateMismatch(k,message)}
