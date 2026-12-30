package com.mobilemcp.pro.service

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import java.io.File

/** The locally verified Claude/glibc payload. Android still owns process permissions. */
internal object NativeClaude {
    private val sonames = linkedMapOf(
        "ld-linux-aarch64.so.1" to "libpoco_claude_ld.so",
        "libc.so.6" to "libpoco_claude_c.so",
        "libm.so.6" to "libpoco_claude_m.so",
        "libpthread.so.0" to "libpoco_claude_pthread.so",
        "libdl.so.2" to "libpoco_claude_dl.so",
        "librt.so.1" to "libpoco_claude_rt.so",
        "libresolv.so.2" to "libpoco_claude_resolv.so",
        "libgcc_s.so.1" to "libpoco_claude_gcc.so",
        "libpoco_claude_compat.so" to "libpoco_claude_compat.so"
    )
    private fun root(c: Context) = File(c.noBackupFilesDir, "computing/native-claude")
    private fun libs(c: Context) = File(c.applicationInfo.nativeLibraryDir)
    private fun binary(c: Context) = File(libs(c), "libpoco_claude.so")
    private fun home(c: Context) = File(root(c), "home")
    private fun ca(c: Context) = File(root(c), "android-system-ca.pem")
    private fun resolver(c: Context) = File(root(c), "resolv.conf")
    fun packaged(c: Context) = binary(c).canExecute() && sonames.values.all { File(libs(c), it).isFile }

    private fun link(alias: File, target: File) {
        check(target.isFile)
        if (runCatching { Os.readlink(alias.path) }.getOrNull() != target.path) {
            alias.delete()
            Os.symlink(target.path, alias.path)
        }
    }

    @Synchronized fun prepare(c: Context): Map<String, String> {
        if (!packaged(c)) return emptyMap()
        val root = root(c).apply { mkdirs() }
        val glibc = File(root, "glibc").apply { mkdirs() }
        home(c).mkdirs()
        File(home(c), "tmp").mkdirs()
        for ((name, lib) in sonames) link(File(glibc, name), File(libs(c), lib))
        // The ELF interpreter has a fixed application-private alias, so an APK
        // replacement can refresh the symlink without patching writable files.
        link(File(root, "ld-linux-aarch64.so.1"), File(libs(c), sonames.getValue("ld-linux-aarch64.so.1")))
        val shell = File(root, "shell")
        val bash = File(libs(c), "libpoco_shell_bash.so")
        if (bash.canExecute()) {
            shell.mkdirs()
            link(File(shell, "bash"), bash)
            for ((name, id) in mapOf("libandroid-support.so" to "support", "libiconv.so" to "iconv",
                "libreadline.so.8" to "readline", "libncursesw.so.6" to "ncurses")) {
                link(File(shell, name), File(libs(c), "libpoco_shell_$id.so"))
            }
        }
        NativeCodex.systemTrust(ca(c))
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val dns = cm?.let { manager ->
            val active = manager.activeNetwork?.let { manager.getLinkProperties(it) }?.dnsServers.orEmpty()
            (active.ifEmpty { manager.allNetworks.flatMap { manager.getLinkProperties(it)?.dnsServers.orEmpty() } })
                .mapNotNull { it.hostAddress }.distinct()
        }.orEmpty()
        resolver(c).writeText(dns.joinToString("", transform = { "nameserver $it\n" }))
        return mapOf("POCO_CLAUDE_BASH" to (if (bash.canExecute()) File(shell, "bash").path else ""),
            "POCO_CLAUDE_BINARY" to binary(c).path,
            "POCO_CLAUDE_HOME" to home(c).path, "POCO_CLAUDE_LIB" to glibc.path,
            "POCO_CLAUDE_CA" to ca(c).path, "POCO_CLAUDE_RESOLV" to resolver(c).path)
    }

    fun status(c: Context) = NativeCapabilities.objectOf(
        "packaged" to packaged(c), "prepared" to (packaged(c) && ca(c).length() > 0 &&
            File(root(c), "ld-linux-aarch64.so.1").canExecute()),
        "login_file_present" to File(home(c), ".claude/.credentials.json").isFile,
        "execution" to "android_app", "version" to if (packaged(c)) "2.1.357" else null)
}
