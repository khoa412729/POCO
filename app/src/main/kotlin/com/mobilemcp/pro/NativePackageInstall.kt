package com.mobilemcp.pro

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

internal object NativePackageInstall {
    private const val PREF="package_install_sessions"
    private const val CHANNEL="package_install_results"
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun save(c:Context,id:Int,data:JsonObject) {
        check(prefs(c).edit().putString(id.toString(),data.toString()).commit())
    }
    fun status(c:Context,id:Int):JsonObject{
        val data=prefs(c).getString(id.toString(),null)?:throw com.mobilemcp.pro.service.StateMismatch("session_id","Unknown install session")
        return JsonParser.parseString(data).asJsonObject.apply {
            addProperty("session_present",c.packageManager.packageInstaller.getSessionInfo(id)!=null)
            if(get("install_state")?.asString=="PENDING_USER_ACTION"){
                val notification=c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull{it.id==id}
                addProperty("confirmation_available",notification?.notification?.contentIntent!=null)
            } else { remove("confirmation_available") }
        }
    }
    fun openConfirmation(c:Context,id:Int):JsonObject {
        val rec=status(c,id)
        com.mobilemcp.pro.service.needState(rec.get("install_state").asString=="PENDING_USER_ACTION","session_id","This install does not wait for a confirmation")
        val n=c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull{it.id==id}
            ?: return rec.apply{addProperty("confirmation_open_requested",false);addProperty("message","Android confirmation notification no longer available")}
        val pi=n.notification.contentIntent?:return rec.apply{addProperty("confirmation_open_requested",false);addProperty("message","Android confirmation intent unavailable")}
        pi.send()
        return JsonObject().apply{addProperty("session_id",id);addProperty("confirmation_open_requested",true);addProperty("outcome_verified",false)}
    }
    fun install(c:Context,file:File,pkg:String,userAction:Boolean=false):JsonObject = installSet(c,listOf(file),pkg,userAction)
    fun installSet(c:Context,files:List<File>,pkg:String,userAction:Boolean=false):JsonObject {
        require(files.isNotEmpty())
        val file=files.first()
        val pm=c.packageManager
        val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        if(!pm.canRequestPackageInstalls() && !dpm.isDeviceOwnerApp(c.packageName)) {
            return JsonObject().apply {
                addProperty("install_state","FAILED")
                addProperty("message","Android installation source permission required")
                addProperty("outcome_verified",false)
            }
        }
        val archive=pm.getPackageArchiveInfo(file.absolutePath,0)?:throw IllegalArgumentException("Invalid APK")
        require(archive.packageName==pkg){"APK package mismatch"}
        val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply{
            setAppPackageName(pkg)
            setSize(files.sumOf{it.length()})
            if(Build.VERSION.SDK_INT>=31)setRequireUserAction(if(userAction) PackageInstaller.SessionParams.USER_ACTION_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val installer=pm.packageInstaller
        val id=installer.createSession(params)
        val record=JsonObject().apply{
            addProperty("user_action_requested",userAction);addProperty("apk_count",files.size);addProperty("session_id",id);addProperty("package",pkg);addProperty("version_code",archive.longVersionCode)
            addProperty("install_state","COMMITTED");addProperty("outcome_verified",false)
        }
        try {
            save(c,id,record)
            installer.openSession(id).use { session ->
                files.forEachIndexed { i, part ->
                    session.openWrite(if(i==0) "base.apk" else "split_${i}.apk",0,part.length()).use{out->
                        part.inputStream().use{it.copyTo(out)}
                        session.fsync(out)
                    }
                }
                val callback=Intent(c,InstallResultReceiver::class.java).apply{
                    action="com.mobilemcp.pro.INSTALL_RESULT"
                    putExtra("local_session_id",id)
                }
                val pi=PendingIntent.getBroadcast(c,id,callback,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pi.intentSender)
            }
            return status(c,id)
        }catch(e:Exception){
            try{installer.abandonSession(id)}catch(_:Exception){}
            record.addProperty("install_state","FAILED")
            record.addProperty("message",e.javaClass.simpleName+": "+(e.message?:""))
            save(c,id,record)
            return record
        }
    }
    fun onResult(c:Context,intent:Intent){
        val id=intent.getIntExtra("local_session_id",-1)
        val record=try{status(c,id)}catch(_:Exception){return}
        val status=intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)
        record.addProperty("android_status",status)
        if(intent.hasExtra("android.content.pm.extra.LEGACY_STATUS"))record.addProperty("android_legacy_status",intent.getIntExtra("android.content.pm.extra.LEGACY_STATUS",0))
        record.addProperty("other_package",intent.getStringExtra(PackageInstaller.EXTRA_OTHER_PACKAGE_NAME))
        record.addProperty("message",intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        when(status){
            PackageInstaller.STATUS_PENDING_USER_ACTION->{
                record.addProperty("install_state","PENDING_USER_ACTION")
                save(c,id,record)
                @Suppress("DEPRECATION")
                val action=intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if(action!=null){
                    // The notification opens Android's actual confirmation. It does not accept it.
                    val manager=c.getSystemService(NotificationManager::class.java)
                    manager.createNotificationChannel(NotificationChannel(CHANNEL,"Cài ứng dụng",NotificationManager.IMPORTANCE_HIGH))
                    val pi=PendingIntent.getActivity(c,id,action.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    val notification=Notification.Builder(c,CHANNEL)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle("Xác nhận cài ứng dụng")
                        .setContentText(record.get("package").asString)
                        .setContentIntent(pi).setAutoCancel(true)
                        .addAction(Notification.Action.Builder(null,"Mở trình cài",pi).build()).build()
                    try{manager.notify(id,notification)}catch(_:SecurityException){}
                    record.addProperty("confirmation_notification_enabled",manager.areNotificationsEnabled())
                    save(c,id,record)
                }
            }
            PackageInstaller.STATUS_SUCCESS->{
                record.addProperty("install_state","SUCCESS")
                val installed=try { c.packageManager.getPackageInfo(record.get("package").asString,0) } catch(_:PackageManager.NameNotFoundException){null}
                val actual=installed?.longVersionCode
                record.addProperty("observed_version_code",actual)
                record.addProperty("outcome_verified",actual==record.get("version_code").asLong)
                record.addProperty("installed_package",intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME))
                save(c,id,record)
                c.getSystemService(NotificationManager::class.java).cancel(id)
            }
            else->{
                record.addProperty("install_state","FAILED");record.addProperty("outcome_verified",false)
                save(c,id,record)
                c.getSystemService(NotificationManager::class.java).cancel(id)
            }
        }
    }
}
class InstallResultReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action=="com.mobilemcp.pro.INSTALL_RESULT") NativePackageInstall.onResult(context,intent)
    }
}
