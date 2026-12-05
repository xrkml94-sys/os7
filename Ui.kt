package com.originos.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.GridLayout
import android.widget.ImageView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

const val MATCH = -1
const val WRAP = -2

class Palette(val dark: Boolean, val accent: Int) {
    val text: Int = if (dark) Color.WHITE else 0xFF1B1B1F.toInt()
    val sub: Int = if (dark) 0x80FFFFFF.toInt() else 0x66000000
    val scrim: Int = if (dark) 0x80000000.toInt() else 0x40FFFFFF
    val panel: Int = if (dark) 0xF01C1C1E.toInt() else 0xF2F5F5F7.toInt()
    val field: Int = if (dark) 0x33FFFFFF else 0x14000000
    val dockBg: Int = if (dark) 0x55FFFFFF else 0x99FFFFFF.toInt()
    val folderBg: Int = if (dark) 0x66FFFFFF else 0xAAFFFFFF.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun rounded(color: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
    }

fun View.clipRounded(fraction: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, view.width * fraction)
        }
    }
    clipToOutline = true
}

fun View.springTo(
    prop: DynamicAnimation.ViewProperty,
    target: Float,
    stiffness: Float = SpringForce.STIFFNESS_MEDIUM,
    damping: Float = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
): SpringAnimation {
    val a = SpringAnimation(this, prop, target)
    a.spring.setStiffness(stiffness)
    a.spring.setDampingRatio(damping)
    a.start()
    return a
}

fun View.pressEffect() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.springTo(DynamicAnimation.SCALE_X, 0.88f)
                v.springTo(DynamicAnimation.SCALE_Y, 0.88f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.springTo(DynamicAnimation.SCALE_X, 1f)
                v.springTo(DynamicAnimation.SCALE_Y, 1f)
            }
        }
        false
    }
}

/** Uniform OriginOS-style rounded icon (squircle-like). */
fun Context.iconView(d: Drawable, sizeDp: Int): ImageView {
    val s = dp(sizeDp)
    return ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        if (d !is AdaptiveIconDrawable) {
            background = rounded(0xFFF2F2F7.toInt(), s * 0.3f)
            val p = (s * 0.14f).toInt()
            setPadding(p, p, p, p)
        }
        setImageDrawable(d)
        clipRounded(0.3f)
    }
}

/** Folder glyph: rounded tile with up to 4 mini icons. */
fun Context.folderGlyph(items: List<AppItem>, sizeDp: Int, bg: Int): View {
    val s = dp(sizeDp)
    val pad = dp(5)
    val miniDp = (sizeDp - 14) / 2
    val cell = dp(miniDp)
    val grid = GridLayout(this).apply {
        columnCount = 2
        rowCount = 2
        setPadding(pad, pad, pad, pad)
        background = rounded(bg, s * 0.3f)
        clipRounded(0.3f)
    }
    for (item in items.take(4)) {
        val lp = GridLayout.LayoutParams().apply {
            width = cell
            height = cell
            setMargins(dp(1), dp(1), dp(1), dp(1))
        }
        grid.addView(iconView(item.icon, miniDp), lp)
    }
    return grid
}
