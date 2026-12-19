package com.islamiclauncher.app.launcher

import android.content.Context
import android.graphics.*
import android.view.View
import java.time.ZonedDateTime
import kotlin.math.*

internal class DynamicIcon(context: Context, private val calendar: Boolean, private val backgroundColor: Int, private val foreground: Int) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private var now = ZonedDateTime.now()
    private val tick = object : Runnable {
        override fun run() {
            now = ZonedDateTime.now()
            invalidate()
            postDelayed(this, 60_000L - System.currentTimeMillis()%60_000L)
        }
    }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); tick.run() }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    override fun onDraw(canvas: Canvas) {
        val dim = min(width,height).toFloat()
        val center = dim/2
        ink.color = backgroundColor
        if (calendar) {
            bounds.set(.07f*dim,.07f*dim,.93f*dim,.93f*dim)
            canvas.drawRoundRect(bounds,dim*.22f,dim*.22f,ink)
            ink.color = foreground
            ink.textSize = dim*.43f
            ink.textAlign = Paint.Align.CENTER
            ink.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(now.dayOfMonth.toString(), center, dim*.68f, ink)
        } else {
            canvas.drawCircle(center,center,dim*.44f,ink)
            ink.color = foreground
            for (i in 0..11) {
                val a = i*PI/6
                canvas.drawCircle(center+sin(a).toFloat()*dim*.35f,center-cos(a).toFloat()*dim*.35f,dim*.021f,ink)
            }
            ink.strokeWidth = dim*.045f
            ink.strokeCap = Paint.Cap.ROUND
            val hour = (now.hour%12+now.minute/60.0)*PI/6
            val minute = now.minute*PI/30
            canvas.drawLine(center,center,center+(sin(hour)*dim*.22).toFloat(),center-(cos(hour)*dim*.22).toFloat(),ink)
            canvas.drawLine(center,center,center+(sin(minute)*dim*.31).toFloat(),center-(cos(minute)*dim*.31).toFloat(),ink)
        }
    }
}
