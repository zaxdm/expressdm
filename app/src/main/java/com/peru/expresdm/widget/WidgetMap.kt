package com.peru.expresdm.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.peru.expresdm.R
import com.peru.expresdm.data.GeoCoordinate
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.MapTileIndex
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.sin

/**
 * El mapa de los widgets, en claro, como un plano impreso: las calles en
 * tonos de papel y, encima, los micros en su color con su letra donde se
 * sube uno. Nada que ver con el mapa oscuro de otras apps: aquí lo que se ve
 * son los recorridos.
 *
 * Usa las teselas que el mapa de la app ya guardó; las que falten se piden
 * con [fetchMissing], fuera del hilo principal. Sin ninguna, queda el papel
 * con las rutas encima: el widget nunca sale vacío.
 */
object WidgetMap {

    /** Un recorrido de micro, con su letra en [badge] (normalmente donde se sube). */
    data class Line(
        val points: List<GeoCoordinate>,
        @ColorInt val color: Int,
        val label: String? = null,
        val badge: GeoCoordinate? = null
    )

    enum class Pin { YOU, STOP }

    data class Spec(
        val widthDp: Int,
        val heightDp: Int,
        val latitude: Double,
        val longitude: Double,
        val zoom: Int,
        /** Dónde cae [latitude], [longitude] dentro del widget (0–1). */
        val focusX: Float = 0.5f,
        val focusY: Float = 0.5f,
        val lines: List<Line> = emptyList(),
        val pins: List<Pair<GeoCoordinate, Pin>> = emptyList()
    )

    /** Lo que mide una tesela en dp: algo menos de su tamaño, para ver más calles. */
    private const val TILE_DP = 192f
    private const val CORNER_DP = 24f

    /** Lo más que se pide de una vez, para no comerse los datos del usuario. */
    private const val MAX_FETCH = 12
    private const val FETCH_TIMEOUT_MS = 3_000

    /** Mapnik pide guardar las teselas una semana. */
    private const val TILE_KEEP_MS = 7L * 24 * 60 * 60 * 1000

    private val source = TileSourceFactory.MAPNIK
    private val cache: SqlTileWriter? by lazy {
        try {
            SqlTileWriter()
        } catch (e: Exception) {
            Log.w("WidgetMap", "Sin caché de mapas", e)
            null
        }
    }

    /** Las teselas de OpenStreetMap, apagadas a tonos de papel. */
    private val paperTiles: ColorMatrixColorFilter by lazy {
        val matrix = ColorMatrix().apply { setSaturation(0.18f) }
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    0.92f, 0f, 0f, 0f, 22f,
                    0f, 0.9f, 0f, 0f, 20f,
                    0f, 0f, 0.84f, 0f, 16f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ColorMatrixColorFilter(matrix)
    }

    /** Píxeles por dp de los dibujos: más no se nota y gasta la memoria del lanzador. */
    private fun scale(context: Context) = min(context.resources.displayMetrics.density, 2.5f)

    /** El zoom con que [points] caben en [widthDp]×[heightDp] con [paddingDp] de margen. */
    fun fitZoom(points: List<GeoCoordinate>, widthDp: Int, heightDp: Int, paddingDp: Int, maxZoom: Int = 16): Int {
        if (points.size < 2) return maxZoom
        val xs = points.map { worldX(it.longitude, 1.0) }
        val ys = points.map { worldY(it.latitude, 1.0) }
        val spanX = (xs.max() - xs.min()).coerceAtLeast(1e-9)
        val spanY = (ys.max() - ys.min()).coerceAtLeast(1e-9)
        val usableX = (widthDp - 2 * paddingDp).coerceAtLeast(20) / TILE_DP.toDouble()
        val usableY = (heightDp - 2 * paddingDp).coerceAtLeast(20) / TILE_DP.toDouble()
        val zoom = floor(min(log2(usableX / spanX), log2(usableY / spanY))).toInt()
        return zoom.coerceIn(12, maxZoom)
    }

    private class Frame(spec: Spec, s: Float) {
        val width = (spec.widthDp * s).toInt().coerceAtLeast(1)
        val height = (spec.heightDp * s).toInt().coerceAtLeast(1)
        val tilePx = TILE_DP * s
        val world = tilePx * (1 shl spec.zoom).toDouble()
        val originX = worldX(spec.longitude, world) - spec.focusX * width
        val originY = worldY(spec.latitude, world) - spec.focusY * height

        fun project(point: GeoCoordinate) =
            (worldX(point.longitude, world) - originX).toFloat() to (worldY(point.latitude, world) - originY).toFloat()

        fun tiles(zoom: Int): List<Pair<Int, Int>> {
            val count = 1 shl zoom
            val list = mutableListOf<Pair<Int, Int>>()
            for (y in floor(originY / tilePx).toInt()..floor((originY + height) / tilePx).toInt()) {
                if (y !in 0 until count) continue
                for (x in floor(originX / tilePx).toInt()..floor((originX + width) / tilePx).toInt()) list += x to y
            }
            return list
        }
    }

    fun draw(context: Context, spec: Spec): Bitmap {
        val s = scale(context)
        val frame = Frame(spec, s)
        val map = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(map)
        canvas.drawColor(ContextCompat.getColor(context, R.color.widget_map_paper))
        drawTiles(canvas, spec.zoom, frame)

        spec.lines.asReversed().forEach { drawLine(canvas, it, s, frame) }
        spec.lines.asReversed().forEach { drawBadge(canvas, it, s, frame) }
        spec.pins.forEach { (point, kind) ->
            val (x, y) = frame.project(point)
            drawPin(context, canvas, kind, x, y, s)
        }
        return rounded(map, CORNER_DP * s)
    }

    /**
     * Pide al servidor de OpenStreetMap las teselas de [spec] que no estén
     * guardadas. Bloquea: llamar fuera del hilo principal. `true` si trajo alguna.
     */
    fun fetchMissing(context: Context, spec: Spec): Boolean {
        val writer = cache ?: return false
        val frame = Frame(spec, scale(context))
        val count = 1 shl spec.zoom
        val missing = frame.tiles(spec.zoom)
            .map { (x, y) -> Math.floorMod(x, count) to y }
            .filter { (x, y) -> !writer.exists(source, MapTileIndex.getTileIndex(spec.zoom, x, y)) }
            .take(MAX_FETCH)
        var fetched = false
        for ((x, y) in missing) {
            val index = MapTileIndex.getTileIndex(spec.zoom, x, y)
            try {
                val connection = URL(source.getTileURLString(index)).openConnection() as HttpURLConnection
                connection.connectTimeout = FETCH_TIMEOUT_MS
                connection.readTimeout = FETCH_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", Configuration.getInstance().userAgentValue)
                try {
                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        connection.inputStream.use {
                            if (writer.saveFile(source, index, it, System.currentTimeMillis() + TILE_KEEP_MS)) fetched = true
                        }
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                // Sin internet se queda con lo que hay; ya se pedirá en la próxima vuelta.
                Log.i("WidgetMap", "No llegó la tesela $index: ${e.message}")
                return fetched
            }
        }
        return fetched
    }

    private fun worldX(longitude: Double, world: Double) = (longitude + 180.0) / 360.0 * world

    private fun worldY(latitude: Double, world: Double): Double {
        val sine = sin(Math.toRadians(latitude.coerceIn(-85.0, 85.0)))
        return (0.5 - ln((1 + sine) / (1 - sine)) / (4 * PI)) * world
    }

    private fun drawTiles(canvas: Canvas, zoom: Int, frame: Frame) {
        val writer = cache ?: return
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = paperTiles }
        val count = 1 shl zoom
        frame.tiles(zoom).forEach { (x, y) ->
            val tile = try {
                (writer.loadTile(source, MapTileIndex.getTileIndex(zoom, Math.floorMod(x, count), y)) as? BitmapDrawable)?.bitmap
            } catch (e: Exception) {
                null
            } ?: return@forEach
            if (tile.isRecycled) return@forEach
            val left = (x * frame.tilePx - frame.originX).toFloat()
            val top = (y * frame.tilePx - frame.originY).toFloat()
            canvas.drawBitmap(
                tile, Rect(0, 0, tile.width, tile.height), RectF(left, top, left + frame.tilePx, top + frame.tilePx), paint
            )
        }
    }

    private fun drawLine(canvas: Canvas, line: Line, s: Float, frame: Frame) {
        if (line.points.size < 2) return
        val path = Path()
        line.points.forEachIndexed { index, point ->
            val (x, y) = frame.project(point)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        paint.color = Color.WHITE
        paint.strokeWidth = 7 * s
        canvas.drawPath(path, paint)
        paint.color = line.color
        paint.strokeWidth = 4 * s
        canvas.drawPath(path, paint)
    }

    /** La letra del micro en un disco de su color, con un aro blanco, donde se sube uno. */
    private fun drawBadge(canvas: Canvas, line: Line, s: Float, frame: Frame) {
        val label = line.label ?: return
        val (x, y) = frame.project(line.badge ?: return)
        val radius = 10 * s
        if (x < radius || y < radius || x > frame.width - radius || y > frame.height - radius) return
        canvas.drawCircle(x, y, radius + 2 * s, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(3 * s, 0f, 1 * s, Color.argb(80, 0, 0, 0))
        })
        canvas.drawCircle(x, y, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line.color })
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (ColorUtils.calculateLuminance(line.color) > 0.55) Color.BLACK else Color.WHITE
            textSize = (if (label.length > 1) 8.5f else 11f) * s
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(label.take(3), x, y - (text.descent() + text.ascent()) / 2, text)
    }

    private fun drawPin(context: Context, canvas: Canvas, kind: Pin, x: Float, y: Float, s: Float) {
        val brand = ContextCompat.getColor(context, R.color.brand)
        val ink = ContextCompat.getColor(context, R.color.stone_900)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (kind) {
            Pin.YOU -> {
                paint.shader = RadialGradient(
                    x, y, 20 * s,
                    ColorUtils.setAlphaComponent(brand, 120), ColorUtils.setAlphaComponent(brand, 0), Shader.TileMode.CLAMP
                )
                canvas.drawCircle(x, y, 20 * s, paint)
                paint.shader = null
                paint.color = Color.WHITE
                paint.setShadowLayer(3 * s, 0f, 1 * s, Color.argb(90, 0, 0, 0))
                canvas.drawCircle(x, y, 8 * s, paint)
                paint.clearShadowLayer()
                paint.color = ink
                canvas.drawCircle(x, y, 5.5f * s, paint)
            }

            Pin.STOP -> {
                paint.color = Color.WHITE
                paint.setShadowLayer(3 * s, 0f, 1 * s, Color.argb(90, 0, 0, 0))
                canvas.drawCircle(x, y, 11 * s, paint)
                paint.clearShadowLayer()
                paint.color = ink
                canvas.drawCircle(x, y, 9 * s, paint)
                paint.color = brand
                canvas.drawCircle(x, y, 7 * s, paint)
                paint.color = ink
                canvas.drawCircle(x, y, 2.6f * s, paint)
            }
        }
    }

    /** Las esquinas redondeadas: no todos los lanzadores recortan las imágenes de los widgets. */
    private fun rounded(source: Bitmap, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawRoundRect(RectF(0f, 0f, source.width.toFloat(), source.height.toFloat()), radius, radius, paint)
        source.recycle()
        return out
    }
}
