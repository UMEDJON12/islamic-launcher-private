package com.islamiclauncher.app.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View

internal fun blurSurface(view: View): Bitmap? {
    if (view.width <= 0 || view.height <= 0) return null
    val width = (view.width / 12).coerceIn(12, 160)
    val height = (view.height / 12).coerceIn(12, 200)
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(image).apply {
        scale(width.toFloat() / view.width, height.toFloat() / view.height)
        view.draw(this)
    }
    val pixels = IntArray(width * height)
    val work = IntArray(pixels.size)
    image.getPixels(pixels, 0, width, 0, 0, width, height)
    fun blur(src: IntArray, dst: IntArray, horizontal: Boolean) {
        for (y in 0 until height) for (x in 0 until width) {
            var alpha = 0; var red = 0; var green = 0; var blue = 0
            for (k in -3..3) {
                val row = if (horizontal) y else (y+k).coerceIn(0,height-1)
                val col = if (horizontal) (x+k).coerceIn(0,width-1) else x
                val value = src[row*width+col]
                alpha += Color.alpha(value); red += Color.red(value); green += Color.green(value); blue += Color.blue(value)
            }
            dst[y*width+x] = Color.argb(alpha/7,red/7,green/7,blue/7)
        }
    }
    blur(pixels,work,true); blur(work,pixels,false)
    image.setPixels(pixels,0,width,0,0,width,height)
    return image
}
