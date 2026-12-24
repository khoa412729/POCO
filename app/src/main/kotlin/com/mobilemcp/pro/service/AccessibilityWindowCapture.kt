package com.mobilemcp.pro.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import com.google.gson.JsonObject
import com.mobilemcp.pro.model.CommandResponse
import com.mobilemcp.pro.model.FailureCode
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

internal object CaptureStats {
    val requests = AtomicLong()
    val timeouts = AtomicLong()
    val retries = AtomicLong()
    val intervalErrors = AtomicLong()
    val recoveredTimeouts = AtomicLong()
    val internalErrors = AtomicLong()
    val recoveredInternal = AtomicLong()
    val discarded = AtomicLong()
    fun snapshot() = NativeCapabilities.objectOf(
        "requests" to requests.get(), "callback_timeouts" to timeouts.get(),
        "interval_rejections" to intervalErrors.get(), "timeout_recoveries" to recoveredTimeouts.get(),
        "internal_errors" to internalErrors.get(), "internal_recoveries" to recoveredInternal.get(),
        "read_retries" to retries.get(), "discarded_buffers" to discarded.get())
}

// A rate rejection never started a capture. Keep its retry independent
// of callback loss and Android's transient internal capture failure.
internal enum class CaptureFailure { INTERVAL, TIMEOUT, INTERNAL }

internal fun captureFailure(error: Int?): CaptureFailure? = when (error) {
    null -> CaptureFailure.TIMEOUT
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> CaptureFailure.INTERVAL
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> CaptureFailure.INTERNAL
    else -> null
}

private data class Capture(val result: ScreenshotResult? = null, val error: Int? = null)
// Callback only transfers ownership. Copying pixels and JPEG encoding stay on the request worker.
private val handoff = Executor { it.run() }

@android.annotation.TargetApi(34)
private fun AccessibilityRuntime.requestScreenshot(window: Int): Capture? {
    val pending = PendingCallback<Capture> {
        it.result?.hardwareBuffer?.let { buffer ->
            buffer.close()
            CaptureStats.discarded.incrementAndGet()
        }
    }
    callbacks.add(pending)
    try {
        RequestDeadline.checkTime()
        if (!attached) return null
        CaptureStats.requests.incrementAndGet()
        service.takeScreenshotOfWindow(window, handoff, object : TakeScreenshotCallback {
            override fun onSuccess(s: ScreenshotResult) = pending.deliver(Capture(result = s))
            override fun onFailure(errorCode: Int) = pending.deliver(Capture(error = errorCode))
        })
        return pending.take(RequestDeadline.remaining(5000))
    } finally {
        callbacks.remove(pending)
        pending.close()
    }
}

private fun AccessibilityRuntime.unchangedForCapture(frame: UiFrame, display: Int): Boolean {
    val current = resolveUiWindow(frame.pkg, display) ?: return false
    try {
        // The same window in the same place. What moves inside it does not stop a picture.
        return current.root.windowId == frame.window && current.geometry.json(gson).toString() == frame.geometry
    } finally {
        current.root.recycle()
    }
}

@android.annotation.TargetApi(34)
internal fun AccessibilityRuntime.captureAppWindow(frame: UiFrame, id: String?, display: Int): CommandResponse {
    fun fail(code: FailureCode, message: String) = CommandResponse.failure(id, code, message)
    if (Build.VERSION.SDK_INT < 34) return fail(FailureCode.SCREENSHOT_UNAVAILABLE, "Window screenshot unavailable on this Android version")
    val retried = mutableSetOf<CaptureFailure>()
    var shot: ScreenshotResult
    while (true) {
        val capture = requestScreenshot(frame.window)
        if (capture?.result != null) {
            shot = capture.result
            break
        }
        if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
        val reason = captureFailure(capture?.error)
        when (reason) {
            CaptureFailure.INTERVAL -> CaptureStats.intervalErrors.incrementAndGet()
            CaptureFailure.TIMEOUT -> CaptureStats.timeouts.incrementAndGet()
            CaptureFailure.INTERNAL -> CaptureStats.internalErrors.incrementAndGet()
            null -> return fail(FailureCode.SCREENSHOT_UNAVAILABLE, "Window screenshot unavailable (code ${capture?.error})")
        }
        if (!retried.add(reason) || RequestDeadline.remaining(5000) == 0L)
            return fail(when (reason) {
                CaptureFailure.TIMEOUT -> FailureCode.SCREENSHOT_TIMEOUT
                CaptureFailure.INTERVAL -> FailureCode.SCREENSHOT_INTERVAL
                CaptureFailure.INTERNAL -> FailureCode.SCREENSHOT_INTERNAL
            }, if (capture == null) "Screenshot timeout" else "Window screenshot unavailable (code ${capture.error})")
        // A failed callback can also consume Android's per-window interval.
        // Timeout has already waited longer than that interval.
        if (reason != CaptureFailure.TIMEOUT) Thread.sleep(RequestDeadline.remaining(400))
        RequestDeadline.checkTime()
        if (!unchangedForCapture(frame, display)) return fail(FailureCode.WINDOW_CHANGED, "Window changed; observe again")
        CaptureStats.retries.incrementAndGet()
    }

    val buffer = shot.hardwareBuffer
    val bitmap = try {
        if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
        RequestDeadline.checkTime()
        val hardware = Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace)
            ?: return fail(FailureCode.SCREENSHOT_UNAVAILABLE, "Screenshot buffer unavailable")
        try { hardware.copy(Bitmap.Config.ARGB_8888, false) } finally { hardware.recycle() }
    } finally {
        buffer.close()
    } ?: return fail(FailureCode.SCREENSHOT_UNAVAILABLE, "Screenshot copy failed")
    try {
        val current = currentGeometry(frame.pkg, display) ?: return fail(FailureCode.WINDOW_CHANGED, "App changed")
        val geo = current.json(gson)
        if (current.rootWindowId != frame.window || !current.validFor(display) || geo.toString() != frame.geometry)
            return fail(FailureCode.GEOMETRY_CHANGED, "Window geometry changed; observe again")
        val out = ByteArrayOutputStream()
        for (quality in listOf(65,55,45,35,25,15)) {
            RequestDeadline.checkTime()
            out.reset()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return fail(FailureCode.SCREENSHOT_UNAVAILABLE, "Screenshot encoding failed")
            if (out.size() <= 1400000) break
        }
        if (out.size() > 1400000) return fail(FailureCode.SCREENSHOT_TOO_LARGE, "Screenshot too large")
        if (!attached) return fail(FailureCode.ACCESSIBILITY_UNBOUND, "Accessibility temporarily unavailable")
        if (CaptureFailure.TIMEOUT in retried) CaptureStats.recoveredTimeouts.incrementAndGet()
        if (CaptureFailure.INTERNAL in retried) CaptureStats.recoveredInternal.incrementAndGet()
        return CommandResponse.success(id, JsonObject().apply {
            addProperty("image", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            addProperty("width", bitmap.width)
            addProperty("height", bitmap.height)
            addProperty("format", "jpeg")
            addProperty("capture_retried", retried.isNotEmpty())
            add("geometry", geo)
            val wb = geo.getAsJsonArray("window_bounds")
            val mapped = wb != null && bitmap.width == wb[2].asInt - wb[0].asInt &&
                bitmap.height == wb[3].asInt - wb[1].asInt
            addProperty("coordinate_mapping_verified", mapped)
            if (mapped) add("image_bounds_screen", wb)
        })
    } finally {
        bitmap.recycle()
    }
}

/** One picture of a window for the owner's own page, without the checks a coordinate needs. */
internal fun AccessibilityRuntime.windowPicture(window: Int, width: Int): Bitmap? {
    if (Build.VERSION.SDK_INT < 34) return null
    val shot = requestScreenshot(window)?.result ?: return null
    try {
        val hardware = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace) ?: return null
        val full = try { hardware.copy(Bitmap.Config.ARGB_8888, false) } finally { hardware.recycle() } ?: return null
        if (full.width <= width) return full
        return Bitmap.createScaledBitmap(full, width, maxOf(1, full.height * width / full.width), true).also { full.recycle() }
    } finally { shot.hardwareBuffer.close() }
}
