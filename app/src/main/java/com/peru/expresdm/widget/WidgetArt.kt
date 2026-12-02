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
 * Lo que los widgets dibujan ellos mismos. Hay dos familias:
 *
 * - la del mapa claro (el viaje y «Mapa de tus micros»): discos de color con
 *   la letra del micro y la barra del viaje sobre una tarjeta de papel;
 * - la del vidrio (los tableros, los avisos y la voz): letras y avisos en
 *   círculos translúcidos de su color, sobre el vidrio oscuro.
 *
 * Todo sale como imagen ya pintada: el lanzador no sabe colorear ni dibujar
 * formas a medida.
 */
object WidgetArt {

    private fun density(context: Context) = context.resources.displayMetrics.density

    private fun square(context: Context, sizeDp: Int): Pair<Bitmap, Canvas> {
        val size = (sizeDp * density(context)).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return bitmap to Canvas(bitmap)
    }

    private fun letterPaint(size: Int, letter: String, @ColorInt color: Int, ratio1: Float, ratio2: Float) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = size * when (letter.length) {
                1 -> ratio1
                2 -> ratio2
                else -> ratio2 * 0.75f
            }
        }

    private fun drawCentered(canvas: Canvas, size: Int, text: String, paint: Paint) =
        canvas.drawText(text.take(3), size / 2f, size / 2f - (paint.descent() + paint.ascent()) / 2, paint)

    /** Los colores de las rutas son oscuros: sobre el vidrio se aclaran un poco. */
    @ColorInt
    fun onGlass(@ColorInt color: Int): Int = ColorUtils.blendARGB(color, Color.WHITE, 0.45f)

    // ---------------------------------------------------------------- mapa claro

    /** La letra de una ruta en un disco de su color, como en la placa del micro. */
    fun disk(context: Context, letter: String, @ColorInt color: Int, sizeDp: Int = 40): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                ColorUtils.blendARGB(color, Color.WHITE, 0.14f), ColorUtils.blendARGB(color, Color.BLACK, 0.08f),
                Shader.TileMode.CLAMP
            )
        })
        val ink = if (ColorUtils.calculateLuminance(color) > 0.55) Color.BLACK else Color.WHITE
        drawCentered(canvas, size, letter, letterPaint(size, letter, ink, 0.56f, 0.44f))
        return bitmap
    }

    /** El icono [icon] en blanco sobre un disco de [color]. */
    fun iconDisk(context: Context, @DrawableRes icon: Int, @ColorInt color: Int, sizeDp: Int = 40): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val glyph = Widgets.icon(context, icon, Color.WHITE, sizeDp = (sizeDp * 0.52f).toInt())
        val offset = (size - glyph.width) / 2f
        canvas.drawBitmap(glyph, offset, offset, null)
        return bitmap
    }

    /**
     * La barra del viaje sobre la tarjeta de papel: se llena hasta donde va el
     * micro y acaba en la parada, amarilla. Sin [progress], punteada.
     */
    fun track(context: Context, widthDp: Int, @ColorInt color: Int, progress: Float?, heightDp: Int = 18): Bitmap {
        val d = density(context)
        val width = (widthDp * d).toInt().coerceAtLeast(1)
        val height = (heightDp * d).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val y = height / 2f
        val start = 6 * d
        val end = width - 8 * d
        val brand = ContextCompat.getColor(context, R.color.brand)
        val ink = ContextCompat.getColor(context, R.color.stone_900)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 5 * d
            this.color = ContextCompat.getColor(context, R.color.widget_card_line)
        }
        if (progress == null) {
            line.color = ContextCompat.getColor(context, R.color.stone_400)
            line.strokeWidth = 3 * d
            line.pathEffect = DashPathEffect(floatArrayOf(5 * d, 6 * d), 0f)
        }
        canvas.drawLine(start, y, end, y, line)
        line.pathEffect = null
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        if (progress != null) {
            val x = start + (end - start) * progress.coerceIn(0f, 1f)
            line.color = color
            canvas.drawLine(start, y, x, y, line)
            dot.color = Color.WHITE
            dot.setShadowLayer(3 * d, 0f, 1 * d, Color.argb(80, 0, 0, 0))
            canvas.drawCircle(x, y, 7 * d, dot)
            dot.clearShadowLayer()
            dot.color = color
            canvas.drawCircle(x, y, 4 * d, dot)
        }
        dot.color = brand
        canvas.drawCircle(end, y, 6 * d, dot)
        dot.color = ink
        canvas.drawCircle(end, y, 2.2f * d, dot)
        return bitmap
    }

    /** El botón de la voz sobre el mapa: un círculo de tinta con el micrófono amarillo. */
    fun mic(context: Context, sizeDp: Int = 36): Bitmap = Widgets.icon(
        context,
        R.drawable.ic_mic,
        ContextCompat.getColor(context, R.color.brand),
        ContextCompat.getColor(context, R.color.stone_900),
        sizeDp = sizeDp,
        insetRatio = 0.27f
    )

    // ---------------------------------------------------------------- vidrio

    /** La letra del micro en su color, dentro de un círculo translúcido del mismo color. */
    fun glassLetter(context: Context, letter: String, @ColorInt color: Int, sizeDp: Int = 32): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        val light = onGlass(color)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = ColorUtils.setAlphaComponent(light, 56)
        })
        drawCentered(canvas, size, letter, letterPaint(size, letter, light, 0.52f, 0.4f))
        return bitmap
    }

    /**
     * La letra del micro en un disco macizo de su color, con un filo claro que
     * lo despega del vidrio: como la placa pintada en el micro.
     */
    fun glassDisk(context: Context, letter: String, @ColorInt color: Int, sizeDp: Int = 32): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        val r = size / 2f
        canvas.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                ColorUtils.blendARGB(color, Color.WHITE, 0.18f), ColorUtils.blendARGB(color, Color.BLACK, 0.06f),
                Shader.TileMode.CLAMP
            )
        })
        val ring = density(context)
        canvas.drawCircle(r, r, r - ring / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ring
            this.color = Color.argb(70, 255, 255, 255)
        })
        val ink = if (ColorUtils.calculateLuminance(color) > 0.55) Color.BLACK else Color.WHITE
        drawCentered(canvas, size, letter, letterPaint(size, letter, ink, 0.52f, 0.4f))
        return bitmap
    }

    /** Un aviso en el vidrio: su icono, de su color, en un círculo translúcido. */
    fun glassIcon(context: Context, @DrawableRes icon: Int, @ColorInt color: Int, sizeDp: Int = 32): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        val light = onGlass(color)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = ColorUtils.setAlphaComponent(light, 56)
        })
        val glyph = Widgets.icon(context, icon, light, sizeDp = (sizeDp * 0.5f).toInt())
        val offset = (size - glyph.width) / 2f
        canvas.drawBitmap(glyph, offset, offset, null)
        return bitmap
    }

    /** Un botón redondo del vidrio: el icono en blanco sobre un círculo apenas más claro. */
    fun glassButton(context: Context, @DrawableRes icon: Int, sizeDp: Int = 32): Bitmap = Widgets.icon(
        context, icon, Color.WHITE, Color.argb(40, 255, 255, 255), sizeDp = sizeDp, insetRatio = 0.28f
    )

    /** La marca de Subo en el vidrio: los escalones en blanco y el pasajero amarillo. */
    fun mark(context: Context, sizeDp: Int = 16): Bitmap {
        val (bitmap, canvas) = square(context, sizeDp)
        val size = bitmap.width
        // El trazo del icono va en una rejilla de 96 y ocupa de 13 a 83: se centra.
        val scale = size / 70f
        canvas.translate(size / 2f, size / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-48f, -47.75f)
        canvas.drawPath(
            Path().apply {
                moveTo(21f, 77f); lineTo(39f, 77f); lineTo(39f, 59f); lineTo(57f, 59f)
                lineTo(57f, 41f); lineTo(75f, 41f)
            },
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 11f
                color = Color.WHITE
            }
        )
        canvas.drawCircle(66f, 22f, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.brand)
        })
        return bitmap
    }
}
