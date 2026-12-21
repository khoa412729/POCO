package com.mobilemcp.pro.service

import com.google.gson.JsonObject

/** Existing capability input validation. Storage scope and permission checks remain at use sites. */
internal fun capValidFilename(n:String)=n.isNotBlank() && n!="." && n!=".." &&
    '/' !in n && 92.toChar() !in n && n.none{it.isISOControl()} && n.toByteArray(Charsets.UTF_8).size<=255
private val sha=Regex("[0-9a-f]{64}")
internal val capTransferPattern=Regex("[a-f0-9]{32}")
internal fun capString(p:JsonObject,k:String):String=p.get(k)?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isString}?.asString?:throw IllegalArgumentException(k)
internal fun capLong(p:JsonObject,k:String):Long=p.get(k)?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isNumber}?.asString?.toLong()?:throw IllegalArgumentException(k)
internal fun capName(p:JsonObject,k:String="name")=capString(p,k).also{require(capValidFilename(it))}
internal fun capDigest(p:JsonObject,k:String="sha256")=capString(p,k).also{require(sha.matches(it))}
internal fun capTransferId(p:JsonObject)=capString(p,"transfer_id").also{require(capTransferPattern.matches(it))}
