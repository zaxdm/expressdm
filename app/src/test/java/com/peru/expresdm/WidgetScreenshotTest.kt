package com.peru.expresdm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import com.peru.expresdm.data.AlertRepository
import com.peru.expresdm.data.AlertType
import com.peru.expresdm.data.Place
import com.peru.expresdm.data.RoadAlert
import com.peru.expresdm.data.SavedPlaceStore
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.ArrivalTarget
import com.peru.expresdm.widget.AlertsWidget
import com.peru.expresdm.widget.SearchWidget
import com.peru.expresdm.widget.TripWidget
import com.peru.expresdm.widget.VoiceWidget
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Dibuja los widgets de la pantalla de inicio, con datos de ejemplo, sobre un
 * fondo de pantalla, y los guarda en `app/build/screenshots/widgets-*.png`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "es-rPE-w411dp-h891dp-xhdpi")
class WidgetScreenshotTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val outputDir = File("build/screenshots").apply { mkdirs() }
    private val density get() = context.resources.displayMetrics.density

    @Test
    fun `captura los widgets`() {
        val now = System.currentTimeMillis()
        val minute = 60_000L
        context.getSharedPreferences("last_position", Context.MODE_PRIVATE).edit()
            .putFloat("lat", -8.111f).putFloat("lon", -79.028f).commit()
        setAlerts(
            listOf(
                RoadAlert("w-1", AlertType.TRAFFIC, -8.112, -79.029, "Av. España", null, now - 6 * minute),
                RoadAlert("w-2", AlertType.ROADWORK, -8.105, -79.020, "Av. Larco", null, now - 45 * minute),
                RoadAlert("w-3", AlertType.CROWDED, -8.118, -79.035, "Óvalo Grau", null, now - 25 * minute)
            )
        )
        val places = SavedPlaceStore.get(context)
        places.save(SavedPlaceStore.Kind.HOME, Place("Casa", "Urb. El Recreo", -8.10, -79.02))
        places.save(SavedPlaceStore.Kind.WORK, Place("Trabajo", "Centro", -8.11, -79.03))
        places.save(SavedPlaceStore.Kind.STUDY, Place("UNT", "Av. Juan Pablo II", -8.12, -79.04))

        val idle = TripWidget.build(context)
        ArrivalAlarmService.start(
            context, ArrivalTarget("b", "Línea B", "Plaza de Armas", -8.1116, -79.0287)
        )
        val trip = TripWidget.build(context)
        ArrivalAlarmService.cancel(context)

        val screen = homeScreen()
        screen.addWidget(SearchWidget.build(context, tall = true), cells = 4 to 2)
        screen.addWidget(SearchWidget.build(context, tall = false), cells = 4 to 1)
        screen.addWidget(trip, cells = 4 to 1)
        screen.addWidget(idle, cells = 4 to 1)
        screen.addWidget(AlertsWidget.build(context, rows = 3), cells = 4 to 3)
        val row = LinearLayout(context)
        screen.addView(row)
        row.addWidget(VoiceWidget.build(context), cells = 1 to 1)
        save(screen, "widgets-inicio")

        setAlerts(emptyList())
    }

    /** Una columna con el degradado de un fondo de pantalla, donde se ponen los widgets. */
    private fun homeScreen(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (16 * density).toInt()
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(46, 120, 128), Color.rgb(30, 44, 70))
        )
    }

    /** Un widget del tamaño de [cells] (ancho × alto) de una pantalla de inicio de 4 columnas. */
    private fun LinearLayout.addWidget(views: RemoteViews, cells: Pair<Int, Int>) {
        val cell = 92 * density
        val holder = FrameLayout(context)
        holder.addView(views.apply(context, holder))
        val params = LinearLayout.LayoutParams((cells.first * cell).toInt(), (cells.second * cell * 0.82f).toInt())
        params.bottomMargin = (12 * density).toInt()
        addView(holder, params)
    }

    private fun save(view: View, name: String) {
        val width = (411 * density).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        FileOutputStream(File(outputDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setAlerts(alerts: List<RoadAlert>) {
        val field = AlertRepository::class.java.getDeclaredField("_alerts").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(AlertRepository) as MutableStateFlow<List<RoadAlert>>).value = alerts
    }
}
