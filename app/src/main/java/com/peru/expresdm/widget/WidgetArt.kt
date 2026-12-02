package com.peru.expresdm.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.peru.expresdm.R

/**
 * Lo que los widgets dibujan ellos mismos, con el aire de un tablero de
 * salidas de terminal: la letra de cada ruta como una paleta de letrero, la
 * barra del viaje hasta la parada y la esfera de la voz.
 *
 * Todo sale como imagen ya pintada: el lanzador no sabe colorear ni dibujar
 * formas a medida.
 */
object WidgetArt {

    private fun density(context: Context) = context.resources.displayMetrics.density

    /**
     * La letra de una ruta como paleta de letrero: un cuadrado de su color,
     * partido por la mitad con su bisagra, y la letra en grande.
     */
    fun flap(context: Context, letter: String, @ColorInt color: Int, sizeDp: Int = 38): Bitmap {
        val d = density(context)
        val size = (sizeDp * d).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        val radius = size * 0.22f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // La mitad de arriba algo más clara, como la paleta que cae.
        paint.shader = LinearGradient(
            0f, 0f, 0f, size.toFloat(),
            intArrayOf(ColorUtils.blendARGB(color, Color.WHITE, 0.14f), color, ColorUtils.blendARGB(color, Color.BLACK, 0.12f)),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = if (ColorUtils.calculateLuminance(color) > 0.55) Color.BLACK else Color.WHITE
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = size * when (letter.length) {
                1 -> 0.62f
                2 -> 0.48f
                else -> 0.34f
            }
        }
        canvas.drawText(letter.take(3), size / 2f, size / 2f - (text.descent() + text.ascent()) / 2, text)

        // La bisagra: una raya fina que parte la paleta, con sus dos muescas.
        paint.color = Color.argb(90, 0, 0, 0)
        canvas.drawRect(0f, size / 2f - 0.6f * d, size.toFloat(), size / 2f + 0.6f * d, paint)
        paint.color = ContextCompat.getColor(context, R.color.ink_800)
        canvas.drawCircle(0f, size / 2f, 2.2f * d, paint)
        canvas.drawCircle(size.toFloat(), size / 2f, 2.2f * d, paint)
        return bitmap
    }

    /** El icono [icon] en blanco sobre una paleta de [color]: los avisos en el mismo tablero. */
    fun iconFlap(context: Context, @DrawableRes icon: Int, @ColorInt color: Int, sizeDp: Int = 38): Bitmap {
        val bitmap = flap(context, "", color, sizeDp)
        val canvas = Canvas(bitmap)
        val glyph = Widgets.icon(context, icon, Color.WHITE, sizeDp = (sizeDp * 0.56f).toInt())
        val offset = (bitmap.width - glyph.width) / 2f
        canvas.drawBitmap(glyph, offset, offset, null)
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
        val ink = ContextCompat.getColor(context, R.color.ink_900)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4 * d
        }

        paint.color = ContextCompat.getColor(context, R.color.ink_700)
        if (progress == null) paint.pathEffect = DashPathEffect(floatArrayOf(5 * d, 6 * d), 0f)
        canvas.drawLine(start, y, end, y, paint)
        paint.pathEffect = null

        // Las cuadras: marcas parejas a lo largo del camino.
        val dots = Paint(Paint.ANTI_ALIAS_FLAG)
        val stops = 6
        val reached = progress ?: -1f
        // Sin viaje la línea ya va punteada: las cuadras sobran.
        if (progress != null) for (i in 1 until stops) {
            val t = i / stops.toFloat()
            dots.color = if (t <= reached) ink else ContextCompat.getColor(context, R.color.stone_500)
            canvas.drawCircle(start + (end - start) * t, y, 1.6f * d, dots)
        }

        if (progress != null) {
            val x = start + (end - start) * progress.coerceIn(0f, 1f)
            paint.color = color
            canvas.drawLine(start, y, x, y, paint)
            for (i in 1 until stops) {
                val t = i / stops.toFloat()
                if (t <= progress) {
                    dots.color = ColorUtils.setAlphaComponent(ink, 150)
                    canvas.drawCircle(start + (end - start) * t, y, 1.6f * d, dots)
                }
            }
            // El micro: dónde va ahora, con su halo.
            dots.color = ColorUtils.setAlphaComponent(color, 80)
            canvas.drawCircle(x, y, 8 * d, dots)
            dots.color = Color.WHITE
            canvas.drawCircle(x, y, 5 * d, dots)
            dots.color = color
            canvas.drawCircle(x, y, 3.2f * d, dots)
        } else {
            dots.color = ContextCompat.getColor(context, R.color.stone_400)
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

    /** La esfera de la voz: amarilla, con su resplandor y el micrófono en medio. */
    fun orb(context: Context, sizeDp: Int = 56): Bitmap {
        val size = (sizeDp * density(context)).toInt().coerceAtLeast(1)
        val center = size / 2f
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val brand = ContextCompat.getColor(context, R.color.brand)
        val light = ContextCompat.getColor(context, R.color.yellow_300)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        paint.shader = RadialGradient(
            center, center, center,
            intArrayOf(ColorUtils.setAlphaComponent(brand, 120), ColorUtils.setAlphaComponent(brand, 0)),
            floatArrayOf(0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(center, center, center, paint)

        val radius = size * 0.34f
        paint.shader = LinearGradient(0f, center - radius, 0f, center + radius, light, brand, Shader.TileMode.CLAMP)
        canvas.drawCircle(center, center, radius, paint)

        val mic = Widgets.icon(context, R.drawable.ic_mic, ContextCompat.getColor(context, R.color.on_brand), sizeDp = 24)
        val half = radius * 0.62f
        canvas.drawBitmap(mic, null, RectF(center - half, center - half, center + half, center + half), Paint(Paint.FILTER_BITMAP_FLAG))
        return bitmap
    }
}
