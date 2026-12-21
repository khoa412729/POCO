package com.mobilemcp.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.provider.Settings
import io.github.muntashirakon.adb.android.AdbMdns
import com.mobilemcp.pro.R
import com.mobilemcp.pro.WirelessAdbActivity

/** A user-started pairing session; the Android pairing code is provided through RemoteInput. */
class AdbPairingNotificationService:Service(){
    companion object{
        const val START="com.mobilemcp.pro.adb.PAIR_START"
        private const val REPLY="com.mobilemcp.pro.adb.PAIR_REPLY"
        private const val STOP="com.mobilemcp.pro.adb.PAIR_STOP"
        private const val CODE="pairing_code"
        private const val CHANNEL="wireless_adb_pairing"
        private const val ID=5118
        @Volatile var state="IDLE"
            private set
        @Volatile var endpoint:String?=null
            private set
    }
    private var discovery:AdbMdns?=null
    @Volatile private var port=0
    @Volatile private var host="127.0.0.1"
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"Wireless ADB pairing",NotificationManager.IMPORTANCE_HIGH))
    }
    private fun serviceIntent(action:String,request:Int,mutable:Boolean=false):PendingIntent{
        return PendingIntent.getService(this,request,Intent(this,AdbPairingNotificationService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or (if(mutable)PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE))
    }
    private fun notification(message:String,canReply:Boolean):Notification{
        val settings=PendingIntent.getActivity(this,5118,Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name)+" · Wireless ADB").setContentText(message).setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(settings).setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Stop pairing",serviceIntent(STOP,5119)).build())
        if(canReply)builder.addAction(Notification.Action.Builder(null,"Enter pairing code",serviceIntent(REPLY,5120,true))
            .addRemoteInput(RemoteInput.Builder(CODE).setLabel("Android 6-digit pairing code").build()).build())
        return builder.build()
    }
    private fun publish(message:String,canReply:Boolean=false){
        getSystemService(NotificationManager::class.java).notify(ID,notification(message,canReply))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            STOP->{stopSelf();return START_NOT_STICKY}
            REPLY->{
                val pin=RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.toString()?.trim()
                val p=port;val h=host
                if(!pin.isNullOrEmpty() && p>0){
                    state="PAIRING";publish("Pairing with Android…")
                    Thread{
                        val result=WirelessAdb.pair(applicationContext,p,pin,h)
                        if(result.get("paired")?.asBoolean==true){
                            val connected=WirelessAdb.connect(applicationContext,null)
                            state=if(connected.get("connected")?.asBoolean==true)"CONNECTED" else "PAIRED"
                            android.os.Handler(mainLooper).post{
                                val message=if(state=="CONNECTED")"Pairing successful. ADB connected." else "Pairing successful. Open "+getString(R.string.app_name)+" to connect."
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                val open=PendingIntent.getActivity(this,5121,Intent(this,WirelessAdbActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                                getSystemService(NotificationManager::class.java).notify(ID+1,Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(getString(R.string.app_name)+" · Wireless ADB").setContentText(message).setContentIntent(open).setAutoCancel(true).build())
                                stopSelf()
                            }
                        }else{
                            state="PAIR_FAILED"
                            publish("Pairing failed. Open a new Android pairing dialog and enter its code.",port>0)
                        }
                    }.start()
                }
                return START_NOT_STICKY
            }
        }
        if(discovery!=null)return START_NOT_STICKY
        state="DISCOVERING";endpoint=null
        startForeground(ID,notification("Open Wireless debugging → Pair device with pairing code.",false))
        try{
            discovery=AdbMdns(applicationContext,AdbMdns.SERVICE_TYPE_TLS_PAIRING){address,newPort->
                if(newPort>0){
                    host=address?.hostAddress?:"127.0.0.1";port=newPort;endpoint="$host:$port"
                    if(state!="PAIRING"){state="CODE_REQUIRED";publish("Pairing endpoint: $endpoint. Enter the code shown by Android.",true)}
                }else{
                    port=0;endpoint=null
                    if(state!="PAIRING"){state="DISCOVERING";publish("Waiting for the Android pairing dialog.")}
                }
            }.also{it.start()}
        }catch(e:Exception){state="DISCOVERY_ERROR";publish(e.message?:e.javaClass.simpleName)}
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        try{discovery?.stop()}catch(_:Exception){}
        discovery=null
        if(state!="CONNECTED" && state!="PAIRED")state="IDLE"
        endpoint=null;stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
