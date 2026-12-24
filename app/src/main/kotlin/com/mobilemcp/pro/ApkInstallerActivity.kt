package com.mobilemcp.pro

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/** Hands a locally selected APK to the Android package installer. */
class ApkInstallerActivity : AppCompatActivity() {
    private val apkMime = "application/vnd.android.package-archive"
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, apkMime)
                    clipData = ClipData.newRawUri("APK", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (e: Exception) {
                Toast.makeText(this, "Không mở được trình cài của Android: " + e.javaClass.simpleName, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            try {
                picker.launch(arrayOf(apkMime, "application/octet-stream"))
            } catch (e: Exception) {
                Toast.makeText(this, "Không mở được bộ chọn tệp: " + e.javaClass.simpleName, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }
}
