import com.google.gson.JsonParser
import com.mobilemcp.pro.service.CommandCatalog
import com.mobilemcp.pro.service.CommandQueue
import com.mobilemcp.pro.service.CommandSpec
import org.junit.Assert.*
import org.junit.Test

/** The table is what clients read; these compare it with the code that runs. */
class CommandCatalogTest {
    private val via = CommandCatalog.commands.groupBy { it.via }.mapValues { (_, v) -> v.associateBy { it.op } }
    private fun names(route: String) = via.getValue(route).keys
    private fun labels(file: String, marker: String) =
        SourceScan.branches(SourceScan.block(file, marker)).keys.flatten().toSet()

    // Every listed command runs, and every command that runs is listed.
    @Test fun wireCommandsAreTheOnesRouted() {
        val routed = labels("UniversalExecutionCore.kt", "when(r.command)")
        assertEquals(routed + "terminal", names("command"))
    }
    @Test fun capabilitiesAreTheOnesHandled() {
        val outer = SourceScan.block("NativeCapabilities.kt", "val result=when(op)")
        val fileOps = SourceScan.branches(outer.substring(outer.indexOf("when(op){"))).keys.flatten()
        assertEquals(SourceScan.branches(outer).keys.flatten().toSet() + fileOps, names("capability"))
    }
    @Test fun screenActionsAreTheOnesPerformed() {
        val core = "UniversalExecutionCore.kt"
        val run = labels(core, "val accepted=when(action)") +
            SourceScan.block(core, "private fun AccessibilityRuntime.gesture").let { Regex("\"([a-z_]+_xy)\"").findAll(it) }.map { it.groupValues[1] } +
            (labels(core, "val action=when(key)") - "recent")
        assertEquals(run, names("ui_act"))
    }
    @Test fun jobActionsAreTheOnesValidated() =
        assertEquals(com.mobilemcp.pro.service.jobActions, names("job_run"))
    @Test fun computingActionsAreTheOnesHandled() {
        val app = labels("EmbeddedRdc.kt", "when (action)")
        val node = listOf("poco.cjs", "compute.cjs").flatMap { file ->
            val text = SourceScan.embedded(file)
            Regex("""p\.action===?'([a-z-]+)'""").findAll(text).map { it.groupValues[1] } +
                Regex("""\['put','get']\.includes\(p\.action\)""").findAll(text).flatMap { listOf("put", "get") }
        }
        // `poco.cjs android` is the shell form; it takes no JSON arguments.
        assertEquals(app + node - "android", names("computing"))
    }
    @Test fun connectivityActionsAreTheOnesHandled() =
        assertEquals(labels("Connectivity.kt", "when (args.get(\"action\")"), names("connectivity"))

    // Declared arguments are those the code reads, with the type it reads them as.
    private fun shown(type: String) = type.removeSuffix("?").let { if (it.startsWith("[")) "array" else it }
    private fun differences(spec: CommandSpec, read: Map<String, String?>): List<String> =
        (read.keys - spec.args.keys).map { "${spec.op}: $it is read, not declared" } +
            (spec.args.keys - read.keys).map { "${spec.op}: $it is declared, not read" } +
            spec.args.filter { (key, type) -> read[key].let { it != null && it != shown(type) } }
                .map { (key, type) -> "${spec.op}: $key is $type, read as ${read[key]}" }
    private fun none(found: List<String>) = assertEquals("", found.joinToString("\n"))
    @Test fun capabilityArgumentsAreTheOnesRead() {
        val outer = SourceScan.block("NativeCapabilities.kt", "val result=when(op)")
        val branches = SourceScan.branches(outer) + SourceScan.branches(outer.substring(outer.indexOf("when(op){")))
        // A tracked source keeps every field it was given, and later calls may override any of them.
        val keepsSource = setOf("apk_track", "apk_check", "apk_reconcile", "apk_update")
        val source = CommandCatalog.sourceFields.keys
        // ReleaseHealth reads its thresholds in a loop.
        val thresholds = Regex("""Triple\("(\w+)"""").findAll(SourceScan.source("ReleaseHealth.kt")).map { it.groupValues[1] }.toSet()
        assertEquals(4, thresholds.size)
        val found = mutableListOf<String>()
        for ((ops, body) in branches) for (op in ops) {
            if (op == "computing" || op == "connectivity") continue
            // Only apk_unpack names its parts; the installers unpack to internal names.
            val read = SourceScan.reads(body).filterKeys { it != "prefix" || op == "apk_unpack" } + if (op == "apk_update_health") thresholds.associateWith { "integer" } else emptyMap()
            val spec = via.getValue("capability").getValue(op)
            // audio_get/audio_set and media_list/media_control share one branch.
            val shared = if (ops.size == 2 && spec.readOnly) read - setOf("volume", "expected_before", "package", "expected_state", "action") else read
            found += differences(spec, shared).filterNot { op in keepsSource && "declared, not read" in it && it.split(' ')[1] in source }
            if (op in keepsSource) found += (source - spec.args.keys).map { "$op: $it can be kept, not declared" }
        }
        none(found)
    }
    @Test fun trackedSourceFieldsAreAllUsed() {
        val lifecycle = SourceScan.source("ApplicationLifecycle.kt")
        for (field in CommandCatalog.sourceFields.keys) assertTrue(field, "\"$field\"" in lifecycle)
    }
    @Test fun screenArgumentsAreTheOnesRead() {
        val core = "UniversalExecutionCore.kt"
        val read = SourceScan.reads(SourceScan.block(core, "private fun AccessibilityRuntime.executeUi")) +
            SourceScan.reads(SourceScan.block(core, "private fun AccessibilityRuntime.gesture")) +
            SourceScan.reads(SourceScan.block(core, "private fun AccessibilityRuntime.observeWindow")) +
            SourceScan.reads(SourceScan.block(core, "private fun Context.globalKey"))
        val declared = (listOf("ui_act", "ui_observe", "ui_screenshot").map { via.getValue("command").getValue(it) } +
            via.getValue("ui_act").values).flatMap { it.args.keys }.toSet()
        assertEquals(read.keys + "display_id", declared)
        none(via.getValue("ui_act").values.flatMap { differences(it, read) }.filter { "read as" in it })
    }
    @Test fun wireArgumentsAreTheOnesRead() {
        val found = mutableListOf<String>()
        for ((ops, body) in SourceScan.branches(SourceScan.block("UniversalExecutionCore.kt", "when(r.command)"))) for (op in ops) {
            if (op in setOf("ui_observe", "get_ui_tree", "ui_act", "ui_screenshot", "screenshot", "capability",
                    "job_run", "job_status", "job_cancel")) continue
            found += differences(via.getValue("command").getValue(op),
                SourceScan.reads(body.replace("automationDisplay(p)", "p.get(\"display_id\")?.asInt")))
        }
        none(found)
    }
    @Test fun connectivityAndComputingArgumentsAreTheOnesRead() {
        val found = mutableListOf<String>()
        for ((ops, body) in SourceScan.branches(SourceScan.block("Connectivity.kt", "when (args.get(\"action\")"))) for (op in ops)
            found += differences(via.getValue("connectivity").getValue(op), SourceScan.reads(body, "args"))
        for ((ops, body) in SourceScan.branches(SourceScan.block("EmbeddedRdc.kt", "when (action)"))) for (op in ops)
            found += differences(via.getValue("computing").getValue(op), SourceScan.reads(body))
        none(found)
        val compute = SourceScan.embedded("compute.cjs").let { it.substring(it.indexOf("async function perform(")) }
        val node = Regex("""\bp\.([a-z_]+)""").findAll(compute).map { it.groupValues[1] }.toSet() - "action"
        val profile = Regex("""function configure\(\{([a-z,]+)}\)""").find(SourceScan.embedded("compute.cjs"))!!.groupValues[1].split(',')
        val direct = setOf("host")
        val app = labels("EmbeddedRdc.kt", "when (action)")
        val declared = via.getValue("computing").values.filter { it.op !in app }.flatMap { it.args.keys }.toSet()
        assertEquals(node + profile + direct, declared)
    }

    // One queue decision. A status question never waits behind a download or an install.
    private fun queue(command: String, params: String = "{}") =
        CommandCatalog.queue(command, JsonParser.parseString(params).asJsonObject)
    @Test fun statusQuestionsDoNotWaitBehindWork() {
        for (op in listOf("catalog", "device", "network", "jobs", "job_list", "audio_get", "adb_status", "embedded_shell_status",
                "apk_status", "apk_sessions", "apk_schedule_status", "apk_installer_connection", "apk_install_info"))
            assertEquals(op, CommandQueue.STATUS, queue("capability", """{"op":"$op"}"""))
        for (op in listOf("computing", "connectivity")) {
            assertEquals(CommandQueue.STATUS, queue("capability", """{"op":"$op"}"""))
            assertEquals(CommandQueue.STATUS, queue("capability", """{"op":"$op","action":"status"}"""))
        }
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":"computing","action":"exec"}"""))
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":"connectivity","action":"restore"}"""))
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":"apk_download"}"""))
    }
    @Test fun existingQueuesAreKept() {
        for (command in listOf("ping", "core_info", "get_device_info", "ui_apps")) assertEquals(CommandQueue.STATUS, queue(command))
        for (command in listOf("job_status", "job_cancel", "terminal")) assertEquals(CommandQueue.IMMEDIATE, queue(command))
        for (command in listOf("ui_act", "ui_observe", "press_key", "job_run", "ui_open")) assertEquals(CommandQueue.FOREGROUND, queue(command))
        for (op in listOf("adb_probe", "adb_connect", "adb_disconnect", "embedded_shell_probe"))
            assertEquals(op, CommandQueue.ADB, queue("capability", """{"op":"$op"}"""))
        for (op in listOf("intent_view", "intent_settings", "file_share", "audio_set", "notification_reply", "media_control"))
            assertEquals(op, CommandQueue.FOREGROUND, queue("capability", """{"op":"$op"}"""))
        for (op in listOf("file_read", "apk_install", "image_ocr", "notifications"))
            assertEquals(op, CommandQueue.BACKGROUND, queue("capability", """{"op":"$op"}"""))
    }
    @Test fun malformedRequestsStillReachAnAnswer() {
        assertEquals(CommandQueue.BACKGROUND, queue("capability"))
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":["x"]}"""))
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":"no_such_op"}"""))
        assertEquals(CommandQueue.BACKGROUND, queue("capability", """{"op":"computing","action":5}"""))
        assertEquals(CommandQueue.FOREGROUND, queue("no_such_command"))
        assertEquals(CommandQueue.STATUS, CommandCatalog.queue("ping", null))
    }
    @Test fun serverHasNoListOfItsOwn() {
        val server = SourceScan.source("WebSocketCommandServer.kt")
        assertFalse(Regex("""setOf\("""").containsMatchIn(server))
        assertTrue("CommandCatalog.queue(" in server)
    }

    // The published form is the one Debian uses for its own operations.
    @Test fun describedInTheSharedShape() {
        val rows = CommandCatalog.describe()
        val install = rows.single { it["via"] == "capability" && it["op"] == "apk_install" }
        assertEquals(setOf("op", "category", "read_only", "args", "via", "queue"), install.keys)
        assertEquals("apps", install["category"])
        assertEquals(false, install["read_only"])
        assertEquals("background", install["queue"])
        assertEquals(mapOf("name" to "filename", "sha256" to "sha256", "package" to "string", "user_action" to "boolean?"), install["args"])
        assertEquals(CommandCatalog.commands.size, rows.map { it["via"] to it["op"] }.toSet().size)
    }
    @Test fun readOnlyMarksOnlyQuestions() {
        val readers = CommandCatalog.commands.filter { it.readOnly }.map { it.via + ":" + it.op }
        for (changes in listOf("capability:file_remove", "capability:apk_install", "capability:adb_connect", "ui_act:click",
                "computing:exec", "connectivity:restore", "command:job_cancel", "capability:tree_import"))
            assertFalse(changes, changes in readers)
        for (question in listOf("command:ping", "command:ui_observe", "capability:catalog", "capability:apk_status",
                "computing:probe", "connectivity:status", "job_run:assert")) assertTrue(question, question in readers)
    }
}
