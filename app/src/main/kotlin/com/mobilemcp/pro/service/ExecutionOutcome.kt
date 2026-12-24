package com.mobilemcp.pro.service
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.ExecutionStatus
import com.mobilemcp.pro.model.FailureCode
import com.mobilemcp.pro.model.FailureCode.*
import java.util.concurrent.TimeoutException

internal fun jobExecutionStatus(state:String?, completed:Int)=when(state){
    "DONE" -> ExecutionStatus.COMPLETED
    "RUNNING","OUTCOME_UNCERTAIN","INTERRUPTED_OR_UNCERTAIN" -> ExecutionStatus.PENDING
    else -> if(completed>0) ExecutionStatus.PARTIAL else ExecutionStatus.FAILED
}

internal fun installExecutionStatus(state:String?, verified:Boolean?)=when(state){
    "FAILED","CANCELLED" -> ExecutionStatus.FAILED
    "UNKNOWN","PENDING_USER_ACTION","COMMITTED" -> ExecutionStatus.PENDING
    "SUCCESS" -> if(verified!=true) ExecutionStatus.PENDING else ExecutionStatus.COMPLETED
    else -> if(verified==false) ExecutionStatus.DISPATCHED else ExecutionStatus.COMPLETED
}

internal fun recoveredJobState(phase:String?,next:Int?,total:Int?,receipts:Int?):String = when {
    phase=="DISPATCHING" || phase=="AWAITING_POST" -> "OUTCOME_UNCERTAIN"
    phase=="VERIFIED" && total!=null && total>0 && next==total && receipts==total -> "DONE"
    else -> "INTERRUPTED"
}

/** The word for a finished command, with the reason when it is not simply done. */
internal class Outcome(val status: ExecutionStatus, val code: String? = null, val message: String? = null)
private val completed = Outcome(ExecutionStatus.COMPLETED)
private val pending = Outcome(ExecutionStatus.PENDING)
private val dispatched = Outcome(ExecutionStatus.DISPATCHED)
private fun failure(code: FailureCode, message: String) = Outcome(ExecutionStatus.FAILED, code.name, message)
private fun JsonObject.word(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString
private fun JsonObject.yes(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asBoolean == true

/**
 * The one place where a capability's own result becomes one of the five shared words. [data] is
 * returned unchanged, so the details a job, an install or a connection records stay readable.
 */
internal fun capabilityResponse(id: String?, op: String, args: JsonObject, data: JsonObject): CommandResponse {
    val o = capabilityOutcome(op, args, data)
    return if (o.status == ExecutionStatus.FAILED)
        CommandResponse.failure(id, o.code ?: OUTCOME_UNCERTAIN.name, o.message ?: o.code.orEmpty(), data)
    else CommandResponse.success(id, data, o.status, o.code)
}

internal fun capabilityOutcome(op: String, args: JsonObject, data: JsonObject): Outcome = when {
    op == "adb_connect" -> if (data.yes("connected")) completed else
        failure(ADB_NOT_CONNECTED, "ADB is not connected: " + (data.word("last_error") ?: "no answer"))
    op == "connectivity" -> if (args.word("action") == "restore") restoreOutcome(data) else completed
    op == "computing" -> computingOutcome(args, data)
    // The session was asked to end, and it did.
    op == "apk_cancel_session" && data.word("install_state") == "CANCELLED" -> completed
    else -> {
        val state = data.word("install_state")
        val status = installExecutionStatus(state, data.get("outcome_verified")?.takeUnless { it.isJsonNull }?.asBoolean)
        if (status != ExecutionStatus.FAILED) Outcome(status)
        else failure(if (state == "CANCELLED") INSTALL_CANCELLED else INSTALL_FAILED, data.word("message") ?: state.orEmpty())
    }
}

/** Android decides whether Wireless debugging comes back on; a request alone is not a restore. */
private fun restoreOutcome(d: JsonObject): Outcome {
    val phase = d.word("last_restore")
    val on = d.yes("wireless_debugging")
    return when {
        !d.yes("autonomous") || !d.yes("auto_reconnect") ->
            failure(RESTORE_NOT_CONFIGURED, "Automatic restore is off, or ADB has not been paired yet")
        !d.yes("wifi") -> failure(WIFI_UNAVAILABLE, "Wi-Fi is not connected")
        !on && phase == "denied" -> failure(RESTORE_DENIED, "Android denied the Wireless debugging setting")
        !on && phase == "rejected" -> failure(RESTORE_REJECTED, "Android rejected the Wireless debugging setting")
        d.yes("native_adb") -> completed
        d.yes("restore_pending") || phase in setOf("requested", "refresh_requested", "rearming") -> pending
        on -> completed
        else -> failure(RESTORE_NOT_APPLIED, "Wireless debugging is still off: " + (phase ?: "unknown"))
    }
}

private fun computingOutcome(args: JsonObject, d: JsonObject): Outcome {
    val error = d.word("error")
    return when {
        // Sent to Debian, answer lost: neither done nor failed.
        error == "COMMAND_OUTCOME_UNKNOWN" -> Outcome(ExecutionStatus.PENDING, error)
        error == "COMMAND_CUT_OFF" -> Outcome(ExecutionStatus.FAILED, error, "The command was cut off before it finished")
        error != null -> Outcome(ExecutionStatus.FAILED, error, "Debian or remote access did not answer: $error")
        else -> when (args.word("action")) {
            "start" -> if (d.word("rdc_phase") == "connected") completed else pending
            "authorize" -> if (d.yes("pairing_available")) dispatched else failure(PAIRING_UNAVAILABLE, "There is no pairing request to open")
            "vm_start" -> when (val launch = d.word("launch")) {
                null, "ready" -> completed
                "background_requested", "guest_service_active", "launch_deferred" -> pending
                else -> if (args.yes("prepare_display")) completed else unopened(launch, VM_START_FAILED, null)
            }
            "vm_open" -> when (val shown = d.word("terminal_open")) {
                null, "terminal_shown" -> completed
                "terminal_started", "terminal_not_foreground" -> dispatched
                else -> unopened(shown, VM_OPEN_FAILED, d.word("terminal_open_message"))
            }
            else -> completed
        }
    }
}
/** A state POCO names, or a network error, is its own reason; anything else is an exception's class name. */
private fun unopened(word: String, other: FailureCode, message: String?) =
    Outcome(ExecutionStatus.FAILED, stateCode(word) ?: other.name, message ?: "Debian was not started: $word")
internal fun stateCode(word: String) = word.takeIf { it.matches(Regex("[a-z_]{4,}|[A-Z][A-Z0-9_]{3,}")) }?.uppercase()

/** A request the code cannot act on. [argument] names the part of the request it is about. */
internal open class Refusal(val code: FailureCode, val argument: String?, message: String) : IllegalArgumentException(message)
internal class InvalidArgument(argument: String, message: String = "Invalid argument: $argument") : Refusal(INVALID_ARGUMENT, argument, message)
/** The request is well formed, but the file, session or player it names is not in that state. */
internal class StateMismatch(argument: String, message: String) : Refusal(STATE_MISMATCH, argument, message)
/** Something only the owner can allow in Android's settings or POCO's folder picker. */
internal class PermissionNeeded(val permission: String) : SecurityException("The owner has not allowed: $permission")

internal fun invalidArgument(id: String?, argument: String, message: String) = failed(id, InvalidArgument(argument, message))

/** Only a command that changes something can leave a doubt; a question that broke has simply failed. */
internal fun capabilityFailure(id: String?, op: String, e: Exception): CommandResponse =
    if (op in CommandCatalog.questions) failed(id, e)
    else failed(id, e, OUTCOME_UNCERTAIN, "Capability failed or outcome uncertain; inspect state")

/** One translation of exceptions for every command; [code] and [message] describe an unexpected one. */
internal fun failed(id: String?, e: Exception, code: FailureCode = EXECUTION_FAILED,
                    message: String = "Execution failed: " + e.javaClass.simpleName): CommandResponse {
    fun about(key: String, value: String?) = value?.let { JsonObject().apply { addProperty(key, it) } }
    return when (e) {
        is TimeoutException -> CommandResponse.failure(id, EXPIRED_DURING_EXECUTION, "Request expired during execution")
        is PermissionNeeded -> CommandResponse.failure(id, PERMISSION_REQUIRED, e.message.orEmpty(), about("permission", e.permission))
        is SecurityException -> CommandResponse.failure(id, PERMISSION_REQUIRED, "Android permission denied: " + e.javaClass.simpleName)
        is Refusal -> CommandResponse.failure(id, e.code, e.message.orEmpty(), about("argument", e.argument))
        is IllegalArgumentException -> CommandResponse.failure(id, PRECONDITION_FAILED, "Invalid argument or current state mismatch" +
            (e.message?.takeUnless { it == "Failed requirement." }?.let { ": $it" } ?: ""))
        // The kinds of exception only: a message can hold a path or an address.
        else -> CommandResponse.failure(id, code, message, about("cause", generateSequence<Throwable>(e) { it.cause }.take(6).joinToString(" < ") { it.javaClass.simpleName }))
    }
}
