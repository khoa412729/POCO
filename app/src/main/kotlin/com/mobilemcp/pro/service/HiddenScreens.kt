package com.mobilemcp.pro.service

import android.graphics.Bitmap
import android.view.accessibility.AccessibilityWindowInfo

/** One window as Android lists it. */
internal data class HiddenWindow(val display: Int, val app: String?, val window: Int, val focused: Boolean)

/** The app on each hidden screen. Debian's Terminal lives on one of its own and has nothing to watch. */
internal fun hiddenApps(windows: List<HiddenWindow>): List<HiddenWindow> = windows.filter { it.display > 0 && it.app != null && it.app != VmStartup.PACKAGE }
    .groupBy { it.display }.toSortedMap().values.map { all -> all.firstOrNull { it.focused } ?: all.first() }

/** What the AI has open where the owner cannot see it, for the owner's eyes only: a picture stays in memory while it is on the page. */
internal object HiddenScreens {
    fun list(): List<HiddenWindow> {
        val service = MobileAccessibilityService.runtime?.service ?: return emptyList(); val all = service.windowsOnAllDisplays; val seen = ArrayList<HiddenWindow>()
        for (i in 0 until all.size()) for (w in all.valueAt(i)) {
            if (w.displayId > 0 && w.type == AccessibilityWindowInfo.TYPE_APPLICATION) { val root = w.root; seen += HiddenWindow(w.displayId, root?.packageName?.toString(), w.id, w.isFocused); root?.recycle() }
            w.recycle()
        }
        return hiddenApps(seen)
    }
    /** The window as it is now, [width] wide, or null when Android gives no picture of it. */
    fun picture(w: HiddenWindow, width: Int): Bitmap? = MobileAccessibilityService.runtime?.windowPicture(w.window, width)
}
