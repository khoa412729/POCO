package com.mobilemcp.pro.service

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import com.mobilemcp.pro.model.FailureCode

@android.annotation.TargetApi(33)
internal data class InputBinding(
    val generation: Long,
    val connection: android.accessibilityservice.InputMethod.AccessibilityInputConnection,
    val imeOptions: Int,
    val actionId: Int
) {
    fun editorAction() = editorAction(actionId, imeOptions)
}

/** What the keyboard's action key would do here; Search where the editor names nothing. */
internal fun editorAction(actionId: Int, imeOptions: Int): Int = when {
    actionId != 0 -> actionId
    imeOptions and EditorInfo.IME_MASK_ACTION > EditorInfo.IME_ACTION_NONE -> imeOptions and EditorInfo.IME_MASK_ACTION
    else -> EditorInfo.IME_ACTION_SEARCH
}

private val keyNames = mapOf("left" to "DPAD_LEFT", "right" to "DPAD_RIGHT", "up" to "DPAD_UP", "down" to "DPAD_DOWN",
    "backspace" to "DEL", "delete" to "FORWARD_DEL", "home" to "MOVE_HOME", "end" to "MOVE_END")

/** Android's number for a key by its short or Android name; null when Android has no such key. */
internal fun editingKey(name: String, codeOf: (String) -> Int): Int? =
    codeOf("KEYCODE_" + (keyNames[name.lowercase()] ?: name.uppercase().removePrefix("KEYCODE_"))).takeIf { it != 0 }

@android.annotation.TargetApi(33)
private fun AccessibilityRuntime.inputBinding(expected: String, remaining: Long): InputBinding? {
    // The service looper owns the binding. Surrounding-text IPC stays on the worker.
    val task = FutureTask<InputBinding?> {
        if (!attached) return@FutureTask null
        val im = service.inputMethod ?: return@FutureTask null
        val info = im.currentInputEditorInfo ?: return@FutureTask null
        if (!im.currentInputStarted || info.packageName != expected) return@FutureTask null
        val ic = im.currentInputConnection ?: return@FutureTask null
        InputBinding(inputGeneration.get(), ic, info.imeOptions, info.actionId)
    }
    if (android.os.Looper.myLooper() == mainLooper) task.run() else mainExecutor.execute(task)
    return try {
        task.get(remaining, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        task.cancel(false)
        throw e
    } catch (_: Exception) {
        task.cancel(false)
        null
    }
}

internal fun AccessibilityNodeInfo.editorValue() =
    if (isShowingHintText) "" else text?.toString().orEmpty()

internal fun String.isEditorBoundary(index: Int): Boolean =
    index in 0..length && (index == 0 || index == length ||
        !this[index - 1].isHighSurrogate() || !this[index].isLowSurrogate())

// A focused node on one display need not own Android's input connection.
// Require the OS input focus, the requested display and the original node to agree.
internal fun AccessibilityRuntime.focusedEditorMatches(
    node: AccessibilityNodeInfo, frame: UiFrame, display: Int, text: String, start: Int, end: Int
): Boolean {
    val root = rootFor(frame.pkg, display) ?: return false
    try {
        if (root.windowId != frame.window) return false
        val focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        try {
            if (focus != node || !focus.isFocused || !focus.isEditable || !focus.isEnabled ||
                focus.editorValue() != text ||
                focus.textSelectionStart != start || focus.textSelectionEnd != end) return false
            val global = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
            return try { global == focus && global.windowId == frame.window } finally { global.recycle() }
        } finally { focus.recycle() }
    } finally { root.recycle() }
}

@android.annotation.TargetApi(33)
private fun InputBinding.readMatches(text: String, start: Int, end: Int): Boolean? {
    // Ask for one unit of context beyond both ends to detect incomplete answers.
    val state = connection.getSurroundingText(start+1, text.length-end+1, 0) ?: return null
    return state.offset == 0 && state.text.toString() == text &&
        state.selectionStart == start && state.selectionEnd == end
}

@android.annotation.TargetApi(33)
internal fun AccessibilityRuntime.awaitVerifiedBinding(
    expected: String, original: String, start: Int, end: Int, stillValid: () -> Boolean
): Pair<InputBinding?, Reason?> {
    val deadline = SystemClock.elapsedRealtime() + RequestDeadline.remaining(4800)
    var sawMismatch = false
    var sawBinding = false
    var tried = false
    while (attached && SystemClock.elapsedRealtime() < deadline && stillValid()) {
        val generation = inputGeneration.get()
        val left = deadline - SystemClock.elapsedRealtime()
        if (left <= 0) break
        val binding = inputBinding(expected, left)
        if (binding != null) {
            sawBinding = true
            when (binding.readMatches(original, start, end)) {
                null -> nativeNullReads.incrementAndGet()
                false -> { nativeMismatchReads.incrementAndGet(); sawMismatch = true }
                true -> if (inputGeneration.get() == binding.generation && stillValid()) {
                    if (tried) nativeRecovered.incrementAndGet()
                    return binding to null
                }
            }
        }
        tried = true
        awaitInputSignal(generation, minOf(180L, deadline - SystemClock.elapsedRealtime()))
    }
    nativePreflightFailures.incrementAndGet()
    return null to when {
        sawMismatch -> Reason(FailureCode.INPUT_MISMATCH, "Native input and Accessibility disagree; no dispatch")
        !sawBinding -> Reason(FailureCode.INPUT_UNAVAILABLE, "Input connection unavailable; no dispatch")
        else -> Reason(FailureCode.INPUT_READBACK_UNAVAILABLE, "Native input readback unavailable; no dispatch")
    }
}

@android.annotation.TargetApi(33)
internal fun AccessibilityRuntime.verifyCommittedText(
    binding: InputBinding, wanted: String, cursor: Int, targetMatches: () -> Boolean
): Pair<Boolean, Boolean> {
    // Wait for both views of the one dispatch. Never re-submit on a late callback.
    val deadline = SystemClock.elapsedRealtime() + RequestDeadline.remaining(3000)
    var native = false
    var accessibility = false
    while (attached && inputGeneration.get() == binding.generation && SystemClock.elapsedRealtime() < deadline) {
        native = binding.readMatches(wanted, cursor, cursor) == true
        accessibility = targetMatches()
        if (native && accessibility && inputGeneration.get() == binding.generation) return true to true
        awaitInputSignal(binding.generation, minOf(120L, deadline - SystemClock.elapsedRealtime()))
    }
    nativePostReadFailures.incrementAndGet()
    return (native && inputGeneration.get() == binding.generation) to accessibility
}
