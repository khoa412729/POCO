package com.mobilemcp.pro.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import com.google.gson.JsonObject

/** No background notification storage or forwarding. Reads are explicit and package-scoped. */
class PilotNotificationService:NotificationListenerService(){
    companion object { @Volatile var instance:PilotNotificationService?=null;private set }
    override fun onListenerConnected(){super.onListenerConnected();instance=this}
    override fun onListenerDisconnected(){instance=null;super.onListenerDisconnected()}
    override fun onDestroy(){instance=null;super.onDestroy()}
    private fun str(p:JsonObject,k:String)=capString(p,k)
    private fun pkg(p:JsonObject)=str(p,"package").also{needArgument(it.matches(Regex("[A-Za-z0-9_.]{3,160}")),"package")}
    private fun title(n:Notification)=n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    internal fun snapshot(p:JsonObject):JsonObject {
        if(!NativeCapabilities.accessGranted(this))throw PermissionNeeded("notification_access")
        val packageName=pkg(p)
        val includeText=p.get("include_text")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean}?.asBoolean==true
        val list=activeNotifications.orEmpty().filter{it.packageName==packageName}.map{
            NativeCapabilities.objectOf("key" to it.key,"package" to it.packageName,"title" to title(it.notification),"category" to it.notification.category,"posted_ms" to it.postTime,
                "reply_available" to it.notification.actions.orEmpty().any{a->a.remoteInputs.orEmpty().any{ri->ri.allowFreeFormInput}}).apply{
                    if(includeText)addProperty("text",it.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
                }
        }
        return NativeCapabilities.objectOf("notifications" to list,"scope" to packageName,"content_retained" to false)
    }
    internal fun reply(p:JsonObject):JsonObject {
        if(!NativeCapabilities.accessGranted(this))throw PermissionNeeded("notification_access")
        val pack=pkg(p);val key=str(p,"key");val expected=str(p,"expected_title");val text=str(p,"text");needArgument(text.isNotBlank(),"text")
        val matches=activeNotifications.orEmpty().filter{it.packageName==pack&&it.key==key&&title(it.notification)==expected}
        needState(matches.size==1,"key","This notification is gone or its title changed")
        val actions=matches[0].notification.actions.orEmpty().filter{a->a.remoteInputs.orEmpty().count{it.allowFreeFormInput}==1}
        needState(actions.size==1,"key","This notification has no single reply action")
        val a=actions[0];needState(a.actionIntent.creatorPackage==pack,"package","The reply action belongs to another app");val inputs=a.remoteInputs.orEmpty().filter{it.allowFreeFormInput}.toTypedArray()
        val intent=Intent();RemoteInput.addResultsToIntent(inputs,intent,Bundle().apply{putCharSequence(inputs[0].resultKey,text)})
        a.actionIntent.send(this,0,intent)
        return NativeCapabilities.objectOf("dispatch_ack" to true,"outcome_verified" to false)
    }
}

