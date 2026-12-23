package com.tjlauncher.app.launcher

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

internal data class LauncherIcon(val state: Drawable.ConstantState, val adaptive: Boolean) {
    fun drawable(resources: Resources): Drawable = state.newDrawable(resources).mutate()
}

internal fun prepareIcon(resources: Resources, source: Drawable, size: Int,
                         badge: (Drawable) -> Drawable): LauncherIcon? {
    val adaptive = source is AdaptiveIconDrawable
    if (adaptive) return badge(source).constantState?.let { LauncherIcon(it, true) }
    val width = source.intrinsicWidth.takeIf { it > 0 } ?: size
    val height = source.intrinsicHeight.takeIf { it > 0 } ?: size
    val ratio = size.toFloat() / maxOf(width,height)
    val x = (size - (width * ratio).toInt().coerceAtLeast(1)) / 2
    val y = (size - (height * ratio).toInt().coerceAtLeast(1)) / 2
    val bitmap = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
    source.setBounds(x,y,size-x,size-y)
    source.draw(Canvas(bitmap))
    val pixels = IntArray(size * size)
    bitmap.getPixels(pixels,0,size,0,0,size,size)
    val fit = opticalFit(pixels,size)
    val result = if (fit == null) bitmap else {
        val target = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        Canvas(target).apply {
            translate(size / 2f, size / 2f)
            scale(fit.scale,fit.scale)
            drawBitmap(bitmap,-fit.centerX,-fit.centerY,Paint(Paint.FILTER_BITMAP_FLAG))
        }
        target
    }
    return badge(BitmapDrawable(resources,result)).constantState?.let { LauncherIcon(it,false) }
}
