package com.peru.expresdm.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.peru.expresdm.R

/**
 * Lo que los widgets dibujan ellos mismos, con el aire de un letrero de
 * paradero: la escalera de Subo en la franja amarilla, la letra de cada ruta
 * en un disco de su color y la barra del viaje hasta la parada.
 *
 * Todo sale como imagen ya pintada: el lanzador no sabe colorear ni dibujar
 * formas a medida.
 */
object WidgetArt {

    private fun density(context: Context) = context.resources.displayMetrics.density

    private fun canvasOf(sizePx: Int): Pair<Bitmap, Canvas> {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        return bitmap to Canvas(bitmap)
    }

    /** Un disco de [color] con un leve brillo arriba, como una placa esmaltada. */
    private fun drawDisk(canvas: Canvas, size: Int, @ColorInt color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 0f, size.toFloat(),
            ColorUtils.blendARGB(color, Color.WHITE, 0.16f), ColorUtils.blendARGB(color, Color.BLACK, 0.08f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
    }

    /** La letra de una ruta en un disco de su color, como en la placa del micro. */
    fun disk(context: Context, letter: String, @ColorInt color: Int, sizeDp: Int = 34): Bitmap {
        val size = (sizeDp * density(context)).toInt().coerceAtLeast(1)
        val (bitmap, canvas) = canvasOf(size)
        drawDisk(canvas, size, color)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = if (ColorUtils.calculateLuminance(color) > 0.55) Color.BLACK else Color.WHITE
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = size * when (letter.length) {
                1 -> 0.56f
                2 -> 0.44f
                else -> 0.32f
            }
        }
        canvas.drawText(letter.take(3), size / 2f, size / 2f - (text.descent() + text.ascent()) / 2, text)
        return bitmap
    }

    /** El icono [icon] en blanco sobre un disco de [color]: los avisos en el mismo letrero. */
    fun iconDisk(context: Context, @DrawableRes icon: Int, @ColorInt color: Int, sizeDp: Int = 34): Bitmap {
        val size = (sizeDp * density(context)).toInt().coerceAtLeast(1)
        val (bitmap, canvas) = canvasOf(size)
        drawDisk(canvas, size, color)
        val glyph = Widgets.icon(context, icon, Color.WHITE, sizeDp = (sizeDp * 0.52f).toInt())
        val offset = (size - glyph.width) / 2f
        canvas.drawBitmap(glyph, offset, offset, null)
        return bitmap
    }

    /**
     * La marca de Subo para la franja amarilla: los escalones del micro en
     * tinta y el pasajero que sube en blanco, el mismo trazo del icono.
     */
    fun mark(context: Context, sizeDp: Int = 28): Bitmap {
        val size = (sizeDp * density(context)).toInt().coerceAtLeast(1)
        val (bitmap, canvas) = canvasOf(size)
        val ink = ContextCompat.getColor(context, R.color.widget_band_text)
        // Un disco de tinta muy suave para que la marca se lea como sello.
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(ink, 22)
        })
        // El trazo del icono va en una rejilla de 96 y ocupa de 13 a 83: se centra.
        val scale = size / 96f * 0.98f
        canvas.save()
        canvas.translate(size / 2f, size / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-48f, -47.75f)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 11f
            color = ink
        }
        val steps = Path().apply {
            moveTo(21f, 77f); lineTo(39f, 77f); lineTo(39f, 59f); lineTo(57f, 59f)
            lineTo(57f, 41f); lineTo(75f, 41f)
        }
        canvas.drawPath(steps, stroke)
        canvas.drawCircle(66f, 22f, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
        canvas.restore()
        return bitmap
    }

    /**
     * La barra del viaje: del punto de subida a la parada, con las cuadras de
     * por medio. Con [progress] se llena hasta donde va el micro; sin él es
     * una línea punteada, a la espera de un viaje.
     */
    fun track(context: Context, widthDp: Int, @ColorInt color: Int, progress: Float?, heightDp: Int = 22): Bitmap {
        val d = density(context)
        val width = (widthDp * d).toInt().coerceAtLeast(1)
        val height = (heightDp * d).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val y = height / 2f
        val start = 7 * d
        val end = width - 10 * d
        val brand = ContextCompat.getColor(context, R.color.brand)
        val ink = ContextCompat.getColor(context, R.color.widget_text)
        val muted = ContextCompat.getColor(context, R.color.widget_muted)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4 * d
        }

        paint.color = ContextCompat.getColor(context, R.color.widget_line)
        if (progress == null) {
            paint.color = ColorUtils.setAlphaComponent(muted, 110)
            paint.pathEffect = DashPathEffect(floatArrayOf(5 * d, 6 * d), 0f)
        }
        canvas.drawLine(start, y, end, y, paint)
        paint.pathEffect = null

        val dots = Paint(Paint.ANTI_ALIAS_FLAG)
        if (progress != null) {
            val x = start + (end - start) * progress.coerceIn(0f, 1f)
            paint.color = color
            canvas.drawLine(start, y, x, y, paint)
            // Las cuadras: marcas parejas a lo largo del camino.
            val stops = 6
            for (i in 1 until stops) {
                val t = i / stops.toFloat()
                dots.color = if (t <= progress) ColorUtils.setAlphaComponent(Color.WHITE, 200) else muted
                canvas.drawCircle(start + (end - start) * t, y, 1.6f * d, dots)
            }
            // El micro: dónde va ahora, con su halo.
            dots.color = ColorUtils.setAlphaComponent(color, 70)
            canvas.drawCircle(x, y, 9 * d, dots)
            dots.color = Color.WHITE
            canvas.drawCircle(x, y, 5.5f * d, dots)
            dots.color = color
            canvas.drawCircle(x, y, 3.6f * d, dots)
        } else {
            dots.color = muted
            canvas.drawCircle(start, y, 4 * d, dots)
        }

        // La parada: el punto amarillo al final, donde hay que bajarse.
        dots.color = ink
        canvas.drawCircle(end, y, 8 * d, dots)
        dots.color = brand
        canvas.drawCircle(end, y, 6 * d, dots)
        dots.color = ink
        canvas.drawCircle(end, y, 2.4f * d, dots)
        return bitmap
    }

    /** El botón de la voz: un círculo de tinta con el micrófono amarillo. */
    fun mic(context: Context, sizeDp: Int = 34): Bitmap = Widgets.icon(
        context,
        R.drawable.ic_mic,
        ContextCompat.getColor(context, R.color.brand),
        ContextCompat.getColor(context, R.color.widget_band_text),
        sizeDp = sizeDp,
        insetRatio = 0.27f
    )
}
