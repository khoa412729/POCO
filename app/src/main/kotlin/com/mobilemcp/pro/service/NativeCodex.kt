package com.mobilemcp.pro.service

import android.content.Context
import android.util.Base64
import java.io.File
import java.security.KeyStore

/** Android-installed native Codex and its own login/state. No guest dependency. */
internal object NativeCodex {
    private fun libs(c: Context) = File(c.applicationInfo.nativeLibraryDir)
    fun home(c: Context) = File(c.noBackupFilesDir, "computing/native-codex")
    private fun binary(c: Context) = File(libs(c), "libpoco_codex.so")
    private fun helper(c: Context) = File(libs(c), "libpoco_codex_code_mode_host.so")
    private fun ca(c: Context) = File(home(c), "android-system-ca.pem")

    fun packaged(c: Context) = binary(c).canExecute() && helper(c).canExecute()

    /** Write Android's existing system trust roots; TLS verification remains on. */
    fun prepare(c: Context): Map<String, String> {
        if (!packaged(c)) return emptyMap()
        val home = home(c).apply { mkdirs() }
        File(home, "tmp").mkdirs()
        systemTrust(ca(c))
        return mapOf("POCO_CODEX_BINARY" to binary(c).path, "POCO_CODEX_HELPER" to helper(c).path,
            "POCO_CODEX_HOME" to home.path, "POCO_CODEX_CA" to ca(c).path)
    }

    internal fun systemTrust(dst: File) {
        val roots = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val temp = File(dst.parentFile, "android-system-ca.tmp")
        var count = 0
        temp.bufferedWriter().use { writer ->
            val names = roots.aliases()
            while (names.hasMoreElements()) {
                val alias = names.nextElement()
                if (!alias.startsWith("system:")) continue
                val cert = roots.getCertificate(alias) ?: continue
                writer.appendLine("-----BEGIN CERTIFICATE-----")
                writer.appendLine(Base64.encodeToString(cert.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
                writer.appendLine("-----END CERTIFICATE-----")
                count++
            }
        }
        check(count > 0 && temp.renameTo(dst))
    }

    fun status(c: Context) = NativeCapabilities.objectOf(
        "packaged" to packaged(c), "prepared" to (packaged(c) && ca(c).length() > 0),
        "login_file_present" to File(home(c), ".codex/auth.json").isFile,
        "execution" to "android_app", "version" to if (packaged(c)) "0.180.0" else null)
}
