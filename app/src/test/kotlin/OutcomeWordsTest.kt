import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.ExecutionStatus
import com.mobilemcp.pro.model.ExecutionStatus.*
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.service.*
import java.util.concurrent.TimeoutException
import org.junit.Assert.*
import org.junit.Test

/** One vocabulary: five words for the outcome, one short code for the reason. */
class OutcomeWordsTest {
    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun answer(op: String, result: String, args: String = "{}") = capabilityResponse("1", op, json(args), json(result))
    private fun check(r: CommandResponse, status: ExecutionStatus, code: String? = null) {
        assertEquals(status, r.status)
        assertEquals(code, r.code)
        assertEquals(status != FAILED && status != PARTIAL, r.success)
        if (!r.success) assertTrue(!r.error.isNullOrBlank())
    }

    @Test fun adbConnectSaysWhetherItConnected() {
        val lost = answer("adb_connect", """{"connected":false,"last_error":"LocalAdbDiscoveryTimeout"}""")
        check(lost, FAILED, "ADB_NOT_CONNECTED")
        assertTrue("LocalAdbDiscoveryTimeout" in lost.error!!)
        assertFalse(lost.data!!["connected"].asBoolean)
        check(answer("adb_connect", """{"connected":true}"""), COMPLETED)
        // Asking is not connecting: a disconnected answer is still a complete one.
        check(answer("adb_status", """{"connected":false,"last_error":"X"}"""), COMPLETED)
        check(answer("adb_disconnect", """{"connected":false}"""), COMPLETED)
    }

    private fun restore(change: String) = json("""{"autonomous":true,"auto_reconnect":true,"wifi":true,"wireless_debugging":false,
        "native_adb":false,"restore_pending":false,"last_restore":"none"}""").apply {
        json(change).entrySet().forEach { (k, v) -> add(k, v) }
    }.toString().let { answer("connectivity", it, """{"action":"restore"}""") }
    @Test fun restoreSaysWhatAndroidDid() {
        check(restore("""{"last_restore":"denied"}"""), FAILED, "RESTORE_DENIED")
        check(restore("""{"last_restore":"rejected"}"""), FAILED, "RESTORE_REJECTED")
        check(restore("""{"last_restore":"system_reverted"}"""), FAILED, "RESTORE_NOT_APPLIED")
        check(restore("""{"wifi":false,"last_restore":"requested"}"""), FAILED, "WIFI_UNAVAILABLE")
        check(restore("""{"autonomous":false}"""), FAILED, "RESTORE_NOT_CONFIGURED")
        check(restore("""{"auto_reconnect":false}"""), FAILED, "RESTORE_NOT_CONFIGURED")
        check(restore("""{"last_restore":"requested","restore_pending":true}"""), PENDING)
        check(restore("""{"last_restore":"rearming"}"""), PENDING)
        check(restore("""{"wireless_debugging":true,"last_restore":"verified","native_adb":true}"""), COMPLETED)
        // A refusal recorded earlier says nothing once the setting is on.
        check(restore("""{"wireless_debugging":true,"last_restore":"denied","native_adb":true}"""), COMPLETED)
        check(answer("connectivity", """{"last_restore":"denied"}"""), COMPLETED)
        check(answer("connectivity", """{"last_restore":"denied"}""", """{"action":"configure"}"""), COMPLETED)
    }

    private fun computing(action: String, result: String) = answer("computing", result, """{"action":"$action"}""")
    @Test fun computingErrorsAreFailures() {
        val refused = computing("probe", """{"error":"ECONNREFUSED","syscall":"connect"}""")
        check(refused, FAILED, "ECONNREFUSED")
        assertEquals("connect", refused.data!!["syscall"].asString)
        check(computing("exec", """{"error":"RUNTIME_NOT_READY","rdc_phase":"preparing"}"""), FAILED, "RUNTIME_NOT_READY")
        check(computing("start", """{"error":"POCO_DISCONNECTED"}"""), FAILED, "POCO_DISCONNECTED")
        // Sent, answer lost: neither done nor failed.
        check(computing("exec", """{"error":"COMMAND_OUTCOME_UNKNOWN"}"""), PENDING, "COMMAND_OUTCOME_UNKNOWN")
        // Debian stopped, or the job was killed: it did not finish, and a repeat is the caller's choice.
        val cut = computing("exec", """{"error":"COMMAND_CUT_OFF","reason":"debian_stopped","job":"x"}""")
        check(cut, FAILED, "COMMAND_CUT_OFF")
        assertEquals("The command was cut off before it finished", cut.error)
        // The command ran; its own exit code is its answer.
        check(computing("exec", """{"exit_code":3,"stdout":""}"""), COMPLETED)
        check(answer("computing", """{"rdc_phase":"connected","diagnostic":"x"}"""), COMPLETED)
    }
    @Test fun startingIsNotStarted() {
        check(computing("vm_start", """{"launch":"ready"}"""), COMPLETED)
        check(computing("vm_start", """{"exit_code":0,"stdout":"id"}"""), COMPLETED)
        for (stage in listOf("background_requested", "guest_service_active", "launch_deferred"))
            check(computing("vm_start", """{"launch":"$stage"}"""), PENDING)
        check(computing("vm_start", """{"launch":"vm_state_unknown"}"""), FAILED, "VM_STATE_UNKNOWN")
        check(computing("vm_start", """{"launch":"IllegalStateException"}"""), FAILED, "VM_START_FAILED")
        check(computing("vm_start", """{"launch":"ETIMEDOUT"}"""), FAILED, "ETIMEDOUT")
        check(answer("computing", """{"launch":"vm_state_unknown","display_id":4}""", """{"action":"vm_start","prepare_display":true}"""), COMPLETED)
        check(computing("start", """{"rdc_phase":"starting"}"""), PENDING)
        check(computing("start", """{"rdc_phase":"connected"}"""), COMPLETED)
        check(computing("authorize", """{"pairing_available":false}"""), FAILED, "PAIRING_UNAVAILABLE")
        check(computing("authorize", """{"pairing_available":true}"""), DISPATCHED)
    }
    @Test fun openingTerminalSaysWhatIsVisible() {
        fun open(word: String) = computing("vm_open", """{"terminal_open":"$word","terminal_open_message":"m"}""")
        check(open("terminal_shown"), COMPLETED)
        check(open("terminal_started"), DISPATCHED)
        check(open("terminal_not_foreground"), DISPATCHED)
        check(open("vm_starting"), FAILED, "VM_STARTING")
        check(open("terminal_on_background_display"), FAILED, "TERMINAL_ON_BACKGROUND_DISPLAY")
        assertEquals("m", open("vm_running").error)
        check(open("SecurityException"), FAILED, "VM_OPEN_FAILED")
    }
    @Test fun installWordsAreKept() {
        check(answer("apk_install", """{"install_state":"FAILED","message":"no"}"""), FAILED, "INSTALL_FAILED")
        check(answer("apk_status", """{"install_state":"CANCELLED"}"""), FAILED, "INSTALL_CANCELLED")
        check(answer("apk_cancel_session", """{"install_state":"CANCELLED","outcome_verified":false}"""), COMPLETED)
        check(answer("apk_install", """{"install_state":"PENDING_USER_ACTION"}"""), PENDING)
        check(answer("intent_view", """{"dispatch_ack":true,"outcome_verified":false}"""), DISPATCHED)
        check(answer("file_list", """{"files":[]}"""), COMPLETED)
    }

    // Every reason has a code, and a wrong argument is named.
    @Test fun exceptionsKeepTheirReason() {
        fun of(e: Exception) = failed("1", e, FailureCode.OUTCOME_UNCERTAIN, "Capability failed or outcome uncertain; inspect state")
        val missing = runCatching { capString(JsonObject(), "package") }.exceptionOrNull() as Exception
        check(of(missing), FAILED, "INVALID_ARGUMENT")
        assertEquals("package", of(missing).data!!["argument"].asString)
        assertTrue("package" in of(missing).error!!)
        check(of(TimeoutException()), FAILED, "EXPIRED_DURING_EXECUTION")
        check(of(PermissionNeeded("notification_access")), FAILED, "PERMISSION_REQUIRED")
        assertEquals("notification_access", of(PermissionNeeded("notification_access")).data!!["permission"].asString)
        check(of(SecurityException()), FAILED, "PERMISSION_REQUIRED")
        check(of(StateMismatch("sha256", "File differs")), FAILED, "STATE_MISMATCH")
        check(of(IllegalArgumentException("Source not tracked")), FAILED, "PRECONDITION_FAILED")
        assertTrue("Source not tracked" in of(IllegalArgumentException("Source not tracked")).error!!)
        check(of(IllegalStateException("x")), FAILED, "OUTCOME_UNCERTAIN")
        assertEquals("Capability failed or outcome uncertain; inspect state", of(IllegalStateException("x")).error)
    }
    @Test fun argumentHelpersNameTheArgument() {
        fun named(name: String, read: () -> Any) {
            val e = runCatching { read() }.exceptionOrNull()
            assertEquals(name, (e as Refusal).argument)
            assertEquals(FailureCode.INVALID_ARGUMENT, e.code)
        }
        val p = json("""{"name":"../x","sha256":"zz","transfer_id":"1","size":"12","enabled":"yes","x":"abc"}""")
        named("name") { capName(p) }
        named("sha256") { capDigest(p) }
        named("transfer_id") { capTransferId(p) }
        named("size") { capLong(p, "size") }
        named("enabled") { capBoolean(p, "enabled") }
        named("x") { capNumber(p, "x") }
        named("y") { capNumber(p, "y") }
        assertEquals(12.5, capNumber(json("""{"x":"12.5"}"""), "x"), 0.0)
    }
    @Test fun jobErrorsNameTheField() {
        fun wrong(plan: String) = (runCatching { jobValidate(json(plan)) }.exceptionOrNull() as Refusal).argument
        val id = "\"job_id\":\"" + "a".repeat(32) + "\""
        val post = """"post":{"package":"a.b","label":"x"}"""
        assertEquals("job_id", wrong("{}"))
        assertEquals("steps", wrong("{$id}"))
        assertEquals("steps", wrong("{$id,\"steps\":[]}"))
        assertEquals("steps[0].action", wrong("""{$id,"steps":[{"action":"fly",$post}]}"""))
        assertEquals("steps[0].post.package", wrong("""{$id,"steps":[{"action":"assert","post":{"label":"x"}}]}"""))
        assertEquals("steps[0].target", wrong("""{$id,"steps":[{"action":"click",$post}]}"""))
        assertEquals("steps[0].display_id", wrong("""{$id,"steps":[{"action":"open","package":"a.b","display_id":4294967296,$post}]}"""))
        assertEquals("budget_ms", wrong("""{$id,"budget_ms":0,"steps":[{"action":"assert",$post}]}"""))
    }
    @Test fun codeTravelsBesideTheSentence() {
        val sent = Gson().toJsonTree(CommandResponse.failure("7", FailureCode.WINDOW_UNAVAILABLE, "Requested window unavailable")).asJsonObject
        assertEquals("WINDOW_UNAVAILABLE", sent["code"].asString)
        assertEquals("Requested window unavailable", sent["error"].asString)
        assertEquals("FAILED", sent["status"].asString)
        assertFalse(Gson().toJsonTree(CommandResponse.success("7", JsonObject())).asJsonObject.has("code"))
    }
    @Test fun everyFailureGoesThroughACode() {
        for ((name, text) in SourceScan.all()) {
            if (name == "Models.kt") continue
            assertFalse("$name builds a response without a code", Regex("""\bCommandResponse\(""").containsMatchIn(text))
            assertFalse("$name fails without a code", Regex("""CommandResponse\.error\(""").containsMatchIn(text))
            assertFalse("$name fails without a code", Regex("""\bfail\(\s*(?:"|if)""").containsMatchIn(text))
        }
    }
    @Test fun screensStillShowWhatDebianReported() {
        for (screen in listOf("ToolsPage.kt", "WirelessPage.kt", "JobsPage.kt")) assertFalse("cap(\"computing\"" in SourceScan.source(screen))
        assertTrue("debian(\"action\" to \"probe\")" in SourceScan.source("ToolsPage.kt"))
    }
    @Test fun onlyOnePlaceChoosesTheWord() {
        val capabilities = SourceScan.source("NativeCapabilities.kt")
        assertFalse("installExecutionStatus" in capabilities)
        assertTrue("capabilityResponse(" in capabilities)
    }
    // A question that broke changed nothing, so its answer is a failure and not a doubt.
    @Test fun onlyAChangeCanBeUncertain() {
        check(capabilityFailure("1", "apk_release", IllegalStateException("x")), FAILED, "EXECUTION_FAILED")
        check(capabilityFailure("1", "file_read", IllegalStateException("x")), FAILED, "EXECUTION_FAILED")
        check(capabilityFailure("1", "file_finish", IllegalStateException("x")), FAILED, "OUTCOME_UNCERTAIN")
        check(capabilityFailure("1", "", IllegalStateException("x")), FAILED, "OUTCOME_UNCERTAIN")
        check(capabilityFailure("1", "apk_download", StateMismatch("name", "A file already has this name")), FAILED, "STATE_MISMATCH")
    }
}
