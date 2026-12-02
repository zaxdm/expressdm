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
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.data.SavedPlaceStore
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.ArrivalTarget
import com.peru.expresdm.widget.AlertsWidget
import com.peru.expresdm.widget.SearchWidget
import com.peru.expresdm.widget.TripWidget
import com.peru.expresdm.widget.VoiceWidget
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun `el tablero pone tantos micros como caben`() {
        assertEquals(2 to true, SearchWidget.layoutFor(230))
        assertEquals(4 to true, SearchWidget.layoutFor(330))
        assertEquals(1 to false, SearchWidget.layoutFor(120))
    }

    @Test
    fun `los avisos dejan sitio para avisar si cabe`() {
        assertEquals(2 to true, AlertsWidget.layoutFor(230))
        assertEquals(1 to false, AlertsWidget.layoutFor(150))
    }

    @Test
    fun `captura los widgets`() {
        val now = System.currentTimeMillis()
        val minute = 60_000L
        context.getSharedPreferences("last_position", Context.MODE_PRIVATE).edit()
            .putFloat("lat", -8.1116f).putFloat("lon", -79.0306f).commit()
        setAlerts(
            listOf(
                RoadAlert("w-1", AlertType.TRAFFIC, -8.1105, -79.0262, "Av. España", null, now - 6 * minute),
                RoadAlert("w-2", AlertType.ROADWORK, -8.1150, -79.0330, "Av. Larco", null, now - 45 * minute),
                RoadAlert("w-3", AlertType.CROWDED, -8.1078, -79.0335, "Óvalo Grau", null, now - 95 * minute)
            )
        )
        val places = SavedPlaceStore.get(context)
        places.save(SavedPlaceStore.Kind.HOME, Place("Casa", "Urb. El Recreo", -8.10, -79.02))
        places.save(SavedPlaceStore.Kind.WORK, Place("Trabajo", "Centro", -8.11, -79.03))
        places.save(SavedPlaceStore.Kind.STUDY, Place("UNT", "Av. Juan Pablo II", -8.12, -79.04))

        val screen = homeScreen()
        screen.addWidget(SearchWidget.build(context, 340, 330), 340, 330)
        val row = LinearLayout(context)
        screen.addView(row)
        row.addWidget(SearchWidget.build(context, 165, 175), 165, 175)
        row.addSpace()
        row.addWidget(VoiceWidget.build(context), 80, 80)
        screen.addWidget(SearchWidget.build(context, 340, 230), 340, 230)
        save(screen, "widgets-tablero")

        val trips = homeScreen()
        trips.addWidget(TripWidget.build(context, ArrivalAlarmService.state.value, 340, 175), 340, 175)
        val route = RouteRepository.all().first()
        val stop = route.stops[route.stops.size / 2]
        ArrivalAlarmService.start(context, ArrivalTarget(route.id, route.name, stop.name, stop.latitude, stop.longitude))
        ArrivalAlarmService.state.value.let { state ->
            TripWidget.build(context, state.copy(distanceMeters = 1400.0), 340, 150)
            trips.addWidget(TripWidget.build(context, state.copy(distanceMeters = 550.0), 340, 150), 340, 150)
            trips.addWidget(TripWidget.build(context, state.copy(distanceMeters = 550.0), 340, 100), 340, 100)
        }
        ArrivalAlarmService.cancel(context)
        trips.addWidget(AlertsWidget.build(context, 230), 340, 230)
        setAlerts(emptyList())
        trips.addWidget(AlertsWidget.build(context, 150), 340, 150)
        save(trips, "widgets-viaje-y-avisos")

        // De noche el papel se apaga y la franja amarilla sigue igual.
        RuntimeEnvironment.setQualifiers("+night")
        val night = homeScreen()
        night.addWidget(SearchWidget.build(context, 340, 230), 340, 230)
        night.addWidget(TripWidget.build(context, ArrivalAlarmService.state.value, 340, 150), 340, 150)
        night.addWidget(AlertsWidget.build(context, 150), 340, 150)
        save(night, "widgets-noche")
    }

    /** Una columna con el degradado de un fondo de pantalla, donde se ponen los widgets. */
    private fun homeScreen(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (16 * density).toInt()
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(120, 70, 150), Color.rgb(40, 30, 70))
        )
    }

    private fun LinearLayout.addWidget(views: RemoteViews, widthDp: Int, heightDp: Int) {
        val holder = FrameLayout(context)
        holder.addView(views.apply(context, holder))
        val params = LinearLayout.LayoutParams((widthDp * density).toInt(), (heightDp * density).toInt())
        params.bottomMargin = (14 * density).toInt()
        addView(holder, params)
    }

    private fun LinearLayout.addSpace() {
        addView(View(context), LinearLayout.LayoutParams((14 * density).toInt(), 1))
    }

    private fun save(view: View, name: String) {
        val width = (380 * density).toInt()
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
