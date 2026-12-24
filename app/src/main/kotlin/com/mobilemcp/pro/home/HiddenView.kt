package com.mobilemcp.pro.home

import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.mobilemcp.pro.service.HiddenWindow

/** What the hidden screen shows now. The picture is replaced in place, so the page around it stays still. */
internal class HiddenView(private val kit: Kit, private val tall: Float) : FrameLayout(kit.c) {
    private val picture = ImageView(kit.c).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; background = kit.shape(Ink.WELL, 12); clipToOutline = true }
    private val words = kit.word("Đang lấy hình…", 15f, kit.regular, Ink.SOFT)
    private var at: Bitmap? = null
    init { addView(words, LayoutParams(-2, -2)); addView(picture, LayoutParams(-2, -2)); picture.visibility = View.GONE; picture.maxHeight = kit.px(tall).toInt() }
    fun show(name: String, shot: HiddenShot?) {
        contentDescription = "Màn hình ẩn đang mở $name"
        if (shot == null) return
        words.text = "Ứng dụng này không cho chụp hình."; val b = shot.picture
        words.visibility = if (b == null) View.VISIBLE else View.GONE; picture.visibility = if (b == null) View.GONE else View.VISIBLE
        if (b != null && b !== at) { picture.setImageBitmap(b); at = b }
    }
}
/** One look at a hidden screen: the window, and its picture when Android gave one. */
internal class HiddenShot(val window: HiddenWindow, val picture: Bitmap?)
