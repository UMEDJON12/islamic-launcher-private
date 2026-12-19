package com.islamiclauncher.app.islamic_tools

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import com.islamiclauncher.app.core.Store
import com.islamiclauncher.app.core.tr
import kotlin.math.max

object MosqueThemes {
    fun choices(context: Context) = listOf(
        "courtyard" to context.tr("Green courtyard", "Зелёный двор", "Ҳавлии сабз"),
        "dawn" to context.tr("Dawn minarets", "Минареты на рассвете", "Манораҳои субҳ"),
        "night" to context.tr("Night silhouette", "Ночной силуэт", "Симои шаб"),
        "photo" to context.tr("Gallery photo", "Фото из галереи", "Акси нигористон"))
    fun drawable(context: Context, prefix: String, surface: Int): Drawable? {
        if (!Store.bool("${prefix}Backdrop", true)) return null
        val theme = Store.text("${prefix}Theme", "courtyard")
        val bitmap = if (theme == "photo") {
            val source = Store.text("${prefix}Photo")
            if (source.isNotEmpty()) decodePhoto(context, Uri.parse(source)) else null
        } else null
        return MosqueBackdrop(surface, theme, bitmap)
    }

    private fun decodePhoto(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }
}

private class MosqueBackdrop(private val base: Int, private val theme: String, private val photo: Bitmap?) : Drawable() {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outline = Path()
    private val imageRect = RectF()

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        if (photo != null) {
            val scale = max(w / photo.width, h / photo.height)
            val x = (w - photo.width * scale) / 2
            val y = (h - photo.height * scale) / 2
            canvas.clipRect(0f,0f,w,h)
            imageRect.set(x,y,x+photo.width*scale,y+photo.height*scale)
            ink.color = Color.WHITE
            canvas.drawBitmap(photo,null,imageRect,ink)
            canvas.drawColor((base and 0xFFFFFF) or 0xD9000000.toInt())
        } else {
            val accent = when(theme) {
                "dawn" -> 0xffa66047.toInt()
                "night" -> 0xff40568d.toInt()
                else -> 0xff407c66.toInt()
            }
            canvas.drawColor(base)
            ink.color = accent
            ink.alpha = 26
            canvas.drawCircle(w * .74f, h * .23f, w * .18f, ink)
            canvas.save()
            canvas.translate(0f,h * .50f)
            canvas.scale(w / 400f, h * .50f / 250f)
            ink.alpha = 47
            outline.reset()
            outline.moveTo(0f,250f)
            outline.lineTo(0f,200f)
            outline.lineTo(65f,200f)
            outline.lineTo(65f,146f)
            outline.cubicTo(65f,118f,97f,110f,98f,90f)
            outline.cubicTo(100f,110f,132f,118f,132f,146f)
            outline.lineTo(132f,168f)
            outline.lineTo(153f,168f)
            outline.lineTo(153f,126f)
            outline.cubicTo(153f,86f,209f,75f,210f,46f)
            outline.cubicTo(212f,75f,268f,86f,268f,126f)
            outline.lineTo(268f,191f)
            outline.lineTo(400f,191f)
            outline.lineTo(400f,250f)
            outline.close()
            canvas.drawPath(outline,ink)
            canvas.drawRect(304f,73f,323f,230f,ink)
            outline.reset()
            outline.moveTo(299f,74f); outline.lineTo(313.5f,35f); outline.lineTo(328f,74f); outline.close()
            canvas.drawPath(outline,ink)
            canvas.restore()
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.OPAQUE
}
