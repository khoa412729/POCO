package com.mobilemcp.pro
import android.os.Bundle
import android.content.Intent
import android.content.ClipDescription
import android.provider.Settings
import android.text.InputType
import android.widget.*
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.mobilemcp.pro.service.WirelessAdb
import com.mobilemcp.pro.service.Connectivity

class WirelessAdbActivity:AppCompatActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        title="Wireless ADB"
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,24)}
        val status=TextView(this)
        val prefs=getSharedPreferences("wireless_adb_ui",MODE_PRIVATE)
        fun label(s:String){layout.addView(TextView(this).apply{text=s;setPadding(0,20,0,4)})}
        fun address(h:String,old:String="")=EditText(this).apply{
            hint=h
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(old)
        }
        val port=address("host:port or port")
        val code=EditText(this).apply{hint="6-digit Android pairing code";inputType=18;setSingleLine(true)}
        val connectPort=address("host:port or port",prefs.getString("connection_endpoint","")?:"")
        fun render(r:com.google.gson.JsonObject){
            val connected=r.get("connected")?.asBoolean==true
            val endpoint=r.get("endpoint")?.takeUnless{it.isJsonNull}?.asString
            val error=r.get("last_error")?.takeUnless{it.isJsonNull}?.asString
            status.text=buildString{
                append(if(connected)"Connected" else "Not connected")
                endpoint?.let{append("\nEndpoint: ");append(it)}
                if(r.has("paired"))append(if(r.get("paired").asBoolean)"\nPairing successful — connect using the connection address." else "\nPairing failed")
                error?.let{append("\n");append(if(it=="AdbPairingRequiredException")"Pair "+getString(R.string.app_name)+" with Android first." else it)}
            }
        }
        fun update(){render(WirelessAdb.status(this))}
        fun task(b:Button,work:()->com.google.gson.JsonObject){
            b.isEnabled=false
            status.text="Working…"
            Thread{val result=try{work()}catch(e:Exception){com.google.gson.JsonObject().apply{addProperty("last_error",e.message?:e.javaClass.simpleName)}}
                runOnUiThread{if(!isDestroyed){render(result);b.isEnabled=true}}
            }.start()
        }
        fun button(text:String,action:(Button)->Unit){layout.addView(Button(this).apply{this.text=text;setOnClickListener{action(this)}})}
        fun endpoint(field:EditText):Pair<String,Int>?{
            return try{WirelessAdb.parseEndpoint(field.text.toString())}catch(e:IllegalArgumentException){field.error=e.message;null}
        }
        fun paste(field:EditText){
            val clipboard=getSystemService(android.content.ClipboardManager::class.java)
            val item=clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)
            if(item!=null)field.setText(item)
        }
        layout.addView(TextView(this).apply{text="Wireless ADB";textSize=24f})
        layout.addView(status)
        label("Tự kết nối")
        val boot = Connectivity.status(this)
        layout.addView(CheckBox(this).apply {
            text = "Khôi phục ADB sau khi khởi động hoặc Wi-Fi trở lại, chuẩn bị Embedded Shell"
            isChecked = boot["autonomous"].asBoolean
            setOnCheckedChangeListener { _, enabled -> Connectivity.configure(this@WirelessAdbActivity, enabled) }
        })
        label(if (boot["write_secure_settings"].asBoolean)
            "Android quản lý ghép đôi và xác nhận mạng. Ngắt kết nối để dừng tự kết nối."
            else "Tự bật Wireless Debugging cần quyền WRITE_SECURE_SETTINGS. Vẫn dùng được các kết nối đã mở.")
        button("Khôi phục kết nối") { b ->
            task(b) {
                val result = Connectivity.handle(this, com.google.gson.JsonObject().apply {
                    addProperty("action", "restore")
                })
                runOnUiThread {
                    val message = when {
                        !result["autonomous"].asBoolean -> "Tự kết nối đang tắt."
                        !result["wifi"].asBoolean -> "Chưa kết nối Wi-Fi."
                        !result["auto_reconnect"].asBoolean -> "Hãy kết nối lại ADB để tiếp tục."
                        result["native_adb"].asBoolean -> "ADB đã kết nối."
                        result["last_restore"].asString == "denied" -> "Android yêu cầu quyền hoặc bật Wireless Debugging trong Cài đặt."
                        else -> "Đang tìm ADB. Chọn Refresh status để kiểm tra."
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
                WirelessAdb.status(this)
            }
        }
        button("Open developer options"){startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}
        label("1. Pair new device")
        button("Pair from notification"){
            val manager=getSystemService(android.app.NotificationManager::class.java)
            if(!manager.areNotificationsEnabled()){
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
            }else{
                startForegroundService(Intent(this,com.mobilemcp.pro.service.AdbPairingNotificationService::class.java).setAction(com.mobilemcp.pro.service.AdbPairingNotificationService.START))
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            }
        }
        layout.addView(TextView(this).apply{text="In Wireless debugging, choose Pair device with pairing code. Enter the pairing address and code shown by Android."})
        layout.addView(port)
        button("Paste pairing address"){paste(port)}
        layout.addView(code)
        button("Pair with Android"){b->
            val ep=endpoint(port)?:return@button
            val pin=code.text.toString().trim()
            if(pin.isEmpty()){code.error="Enter the code shown by Android";return@button}
            task(b){WirelessAdb.pair(this,ep.second,pin,ep.first)}
        }
        label("2. Connect")
        layout.addView(TextView(this).apply{text="Use the IP address and port on the main Wireless debugging screen, not the pairing port. Leave blank for automatic discovery."})
        layout.addView(connectPort)
        button("Paste connection address"){paste(connectPort)}
        button("Connect"){b->
            val raw=connectPort.text.toString().trim()
            val ep=if(raw.isEmpty())null else endpoint(connectPort)?:return@button
            prefs.edit().putString("connection_endpoint",raw).apply()
            task(b){WirelessAdb.connect(this,ep?.second,ep?.first?:"127.0.0.1")}
        }
        button("Discover and connect"){b->task(b){WirelessAdb.connect(this,null)}}
        button("Disconnect"){b->task(b){WirelessAdb.disconnect(this)}}
        button("Refresh status"){update()}
        setContentView(ScrollView(this).apply{addView(layout)})
        update()
    }
}
