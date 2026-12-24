import com.google.gson.Gson
import com.google.gson.JsonParser
import com.mobilemcp.pro.service.*
import com.mobilemcp.pro.service.PartState.*
import org.junit.Assert.*
import org.junit.Test

/** One report says what works now; the title, its light and every client follow it. */
class ReadinessTest {
    private val well = Signals(service = "RUNNING", remotePhase = "connected", accessibilityEnabled = true,
        accessibilityBound = true, adb = true, debianConfigured = true, debian = "ready")
    private fun part(name: String, s: Signals) = Readiness(s).parts.getValue(name).let { it.state to it.code }
    private fun title(s: Signals) = Readiness(s).overall.let { it.title to it.light }

    @Test fun lightFollowsTheTitle() {
        assertEquals("Ready" to Light.GREEN, title(well))
        assertEquals("Reconnecting" to Light.YELLOW, title(well.copy(remotePhase = "reconnecting")))
        assertEquals("Reconnecting" to Light.YELLOW, title(well.copy(remotePhase = "retry_wait")))
        assertEquals("Partially Connected" to Light.YELLOW, title(well.copy(adb = false)))
        assertEquals("Partially Connected" to Light.YELLOW, title(well.copy(debian = "probe_failed")))
        assertEquals("Partially Connected" to Light.YELLOW, title(well.copy(accessibilityBound = false)))
        assertEquals("Partially Connected" to Light.RED, title(well.copy(service = "ERROR")))
        assertEquals("Starting" to Light.YELLOW, title(well.copy(service = "STARTING")))
        assertEquals("Starting" to Light.YELLOW, title(well.copy(remotePhase = "authenticated")))
        assertEquals("Stopped" to Light.RED, title(well.copy(service = "STOPPED")))
        assertEquals("Shutting Down" to Light.RED, title(well.copy(service = "SHUTTING_DOWN", remotePhase = "reconnecting")))
        assertEquals("Ready" to Light.GREEN, title(well.copy(debianConfigured = false, debian = "idle")))
    }
    @Test fun workingIsGreenOnlyWhenEverythingWorks() {
        assertEquals("Working" to Light.GREEN, title(well.copy(jobs = 1)))
        assertEquals("Working" to Light.YELLOW, title(well.copy(compute = 1, adb = false)))
        assertEquals("Working" to Light.GREEN, title(well.copy(remoteProcesses = 2)))
    }
    @Test fun aLockedScreenIsStillReady() {
        assertEquals(READY to "DEVICE_LOCKED", part("screen", well.copy(locked = true, window = false)))
        assertEquals(READY to "WINDOW_UNAVAILABLE", part("screen", well.copy(locked = false, window = false)))
        assertEquals(READY to null, part("screen", well.copy(locked = false, window = true)))
        assertEquals("Ready" to Light.GREEN, title(well.copy(locked = true, window = false)))
        assertEquals(NEEDS_OWNER to "ACCESSIBILITY_DISABLED", part("screen", well.copy(accessibilityEnabled = false, accessibilityBound = false)))
        assertEquals(STARTING to "ACCESSIBILITY_UNBOUND", part("screen", well.copy(accessibilityBound = false)))
    }
    @Test fun remoteAccessNamesWhatIsMissing() {
        fun remote(phase: String, s: Signals = well) = part("remote_access", s.copy(remotePhase = phase))
        assertEquals(READY to null, remote("connected"))
        assertEquals(NEEDS_OWNER to "AUTHORIZATION_REQUIRED", remote("authorization"))
        assertEquals(NEEDS_OWNER to "NOT_ENROLLED", remote("idle", well.copy(enrolled = false)))
        assertEquals(OFF to "REMOTE_ACCESS_OFF", remote("idle", well.copy(remoteEnabled = false)))
        for (phase in listOf("preparing", "starting", "authenticated", "reconnecting", "retry_wait"))
            assertEquals(STARTING to phase.uppercase(), remote(phase))
        for (phase in listOf("prepare_failed", "exited")) assertEquals(FAILED to phase.uppercase(), remote(phase))
        assertEquals(OFF to "STOPPED", remote("stopped"))
        assertEquals(OFF to "IDLE", remote("idle"))
        assertEquals(FAILED to "SOMETHING_NEW", remote("something_new"))
    }
    @Test fun everyRemotePhaseInTheAppIsKnown() {
        val source = SourceScan.source("EmbeddedRdc.kt")
        val phases = Regex("""phase = "([a-z_]+)"""").findAll(source).map { it.groupValues[1] }.toSet() +
            setOf("authenticated", "connected", "reconnecting")
        assertTrue(phases.size >= 10)
        for (phase in phases) assertTrue(phase, phase in Readiness.REMOTE_PHASES)
        val stages = Regex("""stage\s*=\s*"([a-z_]+)"""").findAll(SourceScan.source("VmStartup.kt")).map { it.groupValues[1] }.toSet()
        assertTrue(stages.size >= 5)
        for (stage in stages) assertTrue(stage, stage in Readiness.DEBIAN_STAGES)
    }
    @Test fun adbSaysWhoHasToAct() {
        fun adb(s: Signals) = part("adb", s.copy(adb = false))
        assertEquals(READY to null, part("adb", well))
        assertEquals(OFF to "WIFI_UNAVAILABLE", adb(well.copy(wifi = false)))
        assertEquals(NEEDS_OWNER to "ADB_CONNECT_REQUIRED", adb(well.copy(adbRemembered = false)))
        assertEquals(NEEDS_OWNER to "RESTORE_DENIED", adb(well.copy(wirelessDebugging = false, restore = "denied")))
        assertEquals(STARTING to "ADB_RECONNECTING", adb(well.copy(adbRecovering = true)))
        assertEquals(NEEDS_OWNER to "WIRELESS_DEBUGGING_OFF", adb(well.copy(wirelessDebugging = false, restore = "off")))
        assertEquals(FAILED to "ADB_NOT_CONNECTED", adb(well))
        // Embedded ADB can be connected without Wi-Fi being reported.
        assertEquals(READY to null, part("adb", well.copy(wifi = false)))
    }
    @Test fun shellAndDebian() {
        assertEquals(READY to null, part("app_shell", well.copy(shell = true)))
        assertEquals(OFF to "ON_DEMAND", part("app_shell", well))
        assertEquals(OFF to "ADB_REQUIRED", part("app_shell", well.copy(adb = false)))
        fun debian(stage: String) = part("debian", well.copy(debian = stage))
        assertEquals(READY to null, debian("ready"))
        assertEquals(OFF to "NOT_CONFIGURED", part("debian", well.copy(debianConfigured = false)))
        assertEquals(OFF to "IDLE", debian("idle"))
        for (stage in listOf("background_requested", "guest_service_active", "launch_deferred"))
            assertEquals(STARTING to stage.uppercase(), debian(stage))
        assertEquals(OFF to "POWEROFF_SSH_CLOSED", debian("poweroff_ssh_closed"))
        assertEquals(FAILED to "PROBE_FAILED", debian("probe_failed"))
        // Seen on the phone: Debian is asked before remote access has unpacked its runtime.
        val early = well.copy(debian = "RUNTIME_NOT_READY")
        assertEquals(STARTING to "RUNTIME_NOT_READY", part("debian", early.copy(remotePhase = "preparing")))
        assertEquals(FAILED to "RUNTIME_NOT_READY", part("debian", early))
        assertEquals(FAILED to "ECONNREFUSED", debian("ECONNREFUSED"))
        assertEquals(FAILED to "VM_START_FAILED", debian("IllegalStateException"))
    }
    @Test fun jobsAndPermissions() {
        assertEquals(READY to null, part("jobs", well))
        assertEquals(READY to "ACTIVE", part("jobs", well.copy(jobs = 2)))
        assertEquals(OFF to "STOPPED", part("jobs", well.copy(service = "STOPPED")))
        assertEquals(READY to null, part("permissions", well.copy(sharedFolder = true, notifications = true)))
        assertEquals(NEEDS_OWNER to "PERMISSION_REQUIRED", part("permissions", well.copy(sharedFolder = true)))
        // Optional permissions do not make the phone less ready.
        assertEquals("Ready" to Light.GREEN, title(well.copy(sharedFolder = false, notifications = false)))
    }
    @Test fun detailKeepsItsWording() {
        assertEquals("RDC: connected · Android: ready / ADB: ready · Debian: ready", Readiness(well).detail)
        assertEquals("RDC: retry_wait · Android: accessibility permission required / ADB: offline · Debian: not configured · 1 native job(s) · x",
            Readiness(well.copy(remotePhase = "retry_wait", accessibilityEnabled = false, accessibilityBound = false, adb = false,
                debianConfigured = false, jobs = 1, diagnostic = "x")).detail)
        assertEquals("RDC: connected · Android: starting / ADB: ready · Debian: ready", Readiness(well.copy(service = "STARTING")).detail)
    }
    @Test fun reportIsPlainJson() {
        val json = JsonParser.parseString(Gson().toJson(Readiness(well.copy(adb = false, wifi = false, jobs = 2)).json())).asJsonObject
        assertEquals("Working", json["title"].asString)
        assertEquals("WORKING", json["state"].asString)
        assertEquals("yellow", json["light"].asString)
        val parts = json.getAsJsonObject("parts")
        assertEquals(setOf("remote_access", "screen", "adb", "app_shell", "debian", "jobs", "permissions"), parts.keySet())
        assertEquals("off", parts.getAsJsonObject("adb")["state"].asString)
        assertEquals("WIFI_UNAVAILABLE", parts.getAsJsonObject("adb")["code"].asString)
        assertEquals(2, parts.getAsJsonObject("jobs")["active"].asInt)
        assertEquals(listOf("shared_folder", "notification_access"), parts.getAsJsonObject("permissions").getAsJsonArray("missing").map { it.asString })
        assertFalse(parts.getAsJsonObject("debian").has("code"))
    }
    @Test fun everyReaderUsesTheReport() {
        for (screen in listOf("MainActivity.kt", "HomeText.kt", "JobsPage.kt", "ToolsPage.kt", "SettingsPage.kt", "WirelessPage.kt"))
            assertFalse("$screen has its own rule", "\"RUNNING\" ->" in SourceScan.source(screen).replace("\"RUNNING\" -> \"\$where", ""))
        assertTrue("the home screen reads the report", "HomeState(Readiness.now(" in SourceScan.source("HomeText.kt") && "Snapshot.read(" in SourceScan.source("MainActivity.kt"))
        assertFalse(""""Partially Connected"""" in SourceScan.source("ConnectionForegroundService.kt"))
        assertEquals(2, Regex(""""readiness"""").findAll(SourceScan.source("RuntimeHealth.kt")).count())
    }
}
