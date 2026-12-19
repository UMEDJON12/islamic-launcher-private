package com.islamiclauncher.app.islamic_tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.*

class MoonDisk(context: Context, texture: Bitmap, phase: Double) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val disk = render(texture, phase)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        val side = min(width, height) * .90f
        bounds.set((width-side)/2,(height-side)/2,(width+side)/2,(height+side)/2)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(disk, null, bounds, paint)
    }

    private fun render(texture: Bitmap, phase: Double): Bitmap {
        val size = 246
        val source = IntArray(texture.width * texture.height)
        texture.getPixels(source,0,texture.width,0,0,texture.width,texture.height)
        val result = IntArray(size * size)
        val angle = Math.toRadians(phase)
        val lightX = sin(angle)
        val lightZ = -cos(angle)
        for (pixel in result.indices) {
            val x = ((pixel % size + .5) / size * 2 - 1)
            val y = (1 - (pixel / size + .5) / size * 2)
            val r = x*x + y*y
            if (r >= 1.0) continue
            val z = sqrt(1-r)
            val u = (.5 + atan2(x,z) / (2*PI)) * (texture.width-1)
            val v = (.5 - asin(y) / PI) * (texture.height-1)
            val surface = source[v.toInt() * texture.width + u.toInt()]
            val solar = x * lightX + z * lightZ
            val intensity = (.10 + .90 * solar.coerceAtLeast(0.0).pow(.42)).coerceAtMost(1.0)
            val alpha = ((1-sqrt(r)) * size * .6).coerceIn(0.0,1.0)
            result[pixel] = Color.argb((alpha*255).roundToInt(),(Color.red(surface)*intensity).roundToInt(),
                (Color.green(surface)*intensity).roundToInt(),(Color.blue(surface)*intensity).roundToInt())
        }
        return Bitmap.createBitmap(result,size,size,Bitmap.Config.ARGB_8888)
    }
}
