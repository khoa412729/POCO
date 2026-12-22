package com.mobilemcp.pro

import com.mobilemcp.pro.service.Light
import com.mobilemcp.pro.service.Readiness
import com.mobilemcp.pro.service.RuntimeHealth
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings

import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.mobilemcp.pro.databinding.ActivityMainBinding
import com.mobilemcp.pro.service.ConnectionForegroundService
import com.mobilemcp.pro.service.MobileAccessibilityService
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var isServerRunning = false
    private val exitReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) { finishAndRemoveTask() }
    }
    private val localPrefs get() = getSharedPreferences("local_pilot", MODE_PRIVATE)
    private val folderPicker=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()){ result ->
        val data=result.data
        if(result.resultCode==RESULT_OK && data?.data!=null){
            try{com.mobilemcp.pro.service.NativeCapabilities.rememberTree(this,data.data!!,data.flags);appendLog("Shared folder selected")}
            catch(_:Exception){appendLog("Folder permission not available")}
            syncServiceState()
        }
    }
    private val refresh = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshStatus = object : Runnable {
        override fun run() { syncServiceState(); updateAccessibilityStatus(); refresh.postDelayed(this, 2000) }
    }
    private val dateFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        ContextCompat.registerReceiver(this,exitReceiver,android.content.IntentFilter(ConnectionForegroundService.ACTION_EXITED),ContextCompat.RECEIVER_NOT_EXPORTED)
        updateAccessibilityStatus()
        if (ConnectionForegroundService.state != "SHUTTING_DOWN") {
            ConnectionForegroundService.open(this)
            if (localPrefs.getString("token",null).isNullOrEmpty()) startServer()
        }
    }

    private fun showInstallerConnection() {
        startActivity(Intent(this, OperationsActivity::class.java).putExtra("section","tools"))
    }
    override fun onResume() {
        super.onResume()
        updateAccessibilityStatus()
        updateIPAddress()
        refresh.removeCallbacks(refreshStatus)
        refresh.post(refreshStatus)
        syncServiceState()
    }

    override fun onPause() {
        refresh.removeCallbacks(refreshStatus)
        super.onPause()
    }

    private fun setupUI() {
        binding.switchResumeServer.visibility = android.view.View.GONE
        binding.btnToggleServer.setOnClickListener { stopServer() }

        binding.tvAppVersion.text = getString(R.string.app_name) + "  " + packageManager.getPackageInfo(packageName,0).versionName
        binding.btnWirelessAdb.setOnClickListener { startActivity(Intent(this,WirelessAdbActivity::class.java)) }
        binding.btnDiagnostics.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Input diagnostics")
                .setItems(arrayOf("Gesture Lab","Native Input Lab","Virtual Input Lab","Install APK","Installer connection","Wireless ADB")) { _, which ->
                    if(which==5){startActivity(Intent(this,WirelessAdbActivity::class.java));return@setItems}
                    if(which==4){showInstallerConnection();return@setItems}
                    val intent=when(which){
                        0->Intent(this,TestActivity::class.java).putExtra("gesture_lab",true)
                        1->Intent(this,NativeInputTestActivity::class.java)
                        2->Intent(this,VirtualInputLabActivity::class.java)
                        else->Intent(this,ApkInstallerActivity::class.java)
                    }
                    startActivity(intent)
                }
                .setNegativeButton("Close", null)
                .show()
        }
        binding.btnFolder.setOnClickListener {
            folderPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
        }
        binding.btnNotificationAccess.setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        for ((view,section) in listOf(binding.btnApps to "apps",binding.btnFiles to "files",
                binding.btnJobs to "jobs",binding.btnTools to "tools")) {
            view.setOnClickListener {
                startActivity(Intent(this,OperationsActivity::class.java).putExtra("section",section))
            }
        }
        binding.btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        updateIPAddress()
    }

    private fun startServer() {
        val saved = localPrefs.getString("token", null)
        if (saved != null && saved.matches(Regex("[0-9a-f]{64}"))) {
            startServerWithToken(saved)
            return
        }
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "64-character local token"
            setText(getSharedPreferences("local_pilot", MODE_PRIVATE).getString("token", ""))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Local pilot authentication")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ ->
                val token = input.text.toString().trim()
                if (!token.matches(Regex("[0-9a-f]{64}"))) {
                    appendLog("Invalid token format")
                } else {
                    startServerWithToken(token)
                }
            }.create().apply {
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                show()
            }
    }

    private fun startServerWithToken(token: String) {
        if (!MobileAccessibilityService.isRunning) appendLog("UI commands waiting for Accessibility")

        getSharedPreferences("local_pilot", MODE_PRIVATE).edit().putString("token", token).apply()
        ConnectionForegroundService.open(this)
        try {
            val intent = Intent(this, ConnectionForegroundService::class.java)
                .putExtra(ConnectionForegroundService.EXTRA_PORT, 8765)
                .putExtra(ConnectionForegroundService.EXTRA_TOKEN, token)
            ContextCompat.startForegroundService(this, intent)
            appendLog("Requested local service start")
        } catch (e: Exception) {
            appendLog("Service start failed")
        }
    }

    private fun stopServer() {
        ConnectionForegroundService.manualStop(this)
        syncServiceState()
    }

    private fun syncServiceState() {
        val state = ConnectionForegroundService.state
        isServerRunning = state == "STARTING" || state == "RUNNING"
        binding.btnToggleServer.text = "Disconnect & Exit"
        binding.btnToggleServer.isEnabled = state != "SHUTTING_DOWN"
        val readiness = Readiness.now(this)
        binding.tvStatus.text = readiness.overall.title
        binding.tvCapabilities.text = readiness.detail
        setStatusColor(when(readiness.overall.light){
            Light.GREEN -> R.color.status_connected
            Light.YELLOW -> R.color.status_waiting
            Light.RED -> R.color.status_disconnected
        })
        binding.tvConnections.text = ConnectionForegroundService.connections.toString()
        val folder=if(com.mobilemcp.pro.service.NativeCapabilities.treeUri(this)!=null) "Granted" else "Not selected"
        val notify=if(com.mobilemcp.pro.service.NativeCapabilities.accessGranted(this)) "Granted" else "Not granted"
        binding.tvCapabilities.append("\nShared folder: "+folder+"\nNotification / media: "+notify)
    }

    private fun updateAccessibilityStatus() {
        val info = RuntimeHealth.accessibility(this)
        val screen = Readiness.screen(info["enabled"].asBoolean, info["bound"].asBoolean, info["locked"].asBoolean, info["window_available"].asBoolean)
        val (label, color) = when (screen.code) {
            "ACCESSIBILITY_DISABLED" -> "Off" to R.color.status_disconnected
            "ACCESSIBILITY_UNBOUND" -> "Enabled · waiting for service" to R.color.status_waiting
            "DEVICE_LOCKED" -> "Connected · screen locked" to R.color.status_waiting
            "WINDOW_UNAVAILABLE" -> "Connected · window unavailable" to R.color.status_waiting
            else -> "Connected · window available" to R.color.status_connected
        }
        binding.tvAccessibilityStatus.text = "Accessibility · $label"
        binding.accessibilityIndicator.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ContextCompat.getColor(this@MainActivity, color))
        }
    }

    private fun setStatusColor(colorRes: Int) {
        val color = ContextCompat.getColor(this, colorRes)
        val indicator = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        binding.statusIndicator.background = indicator
        indicator.setColor(color)
    }

    private fun updateIPAddress() {
        binding.tvIpAddress.text = "127.0.0.1:8765"
    }

    private fun appendLog(message: String) {
        val timestamp = dateFormat.format(Date())
        val logLine = "[$timestamp] $message\n"
        binding.tvLog.append(logLine)

        // Auto-scroll
        binding.logScrollView.post {
            binding.logScrollView.fullScroll(android.view.View.FOCUS_DOWN)
        }

        // Keep log size reasonable
        val text = binding.tvLog.text.toString()
        if (text.length > 10000) {
            binding.tvLog.text = text.substring(text.length - 5000)
        }
    }

    override fun onDestroy() {
        refresh.removeCallbacks(refreshStatus)
        unregisterReceiver(exitReceiver)
        super.onDestroy()
    }
}
