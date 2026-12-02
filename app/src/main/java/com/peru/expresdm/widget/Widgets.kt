package com.peru.expresdm.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.ContextThemeWrapper
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.os.bundleOf
import com.peru.expresdm.MainActivity
import com.peru.expresdm.R
import com.peru.expresdm.data.AlertRepository
import com.peru.expresdm.data.BusRoute
import com.peru.expresdm.data.NearbyRoute
import com.peru.expresdm.data.NearbyRoutes
import com.peru.expresdm.data.Place
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.data.SavedPlaceStore
import com.peru.expresdm.data.UserPosition
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.ui.LastPosition
import com.peru.expresdm.ui.RouteAccent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Lo que comparten los widgets de la pantalla de inicio: cómo abren la app,
 * cómo pintan sus iconos y cuándo se vuelven a dibujar.
 *
 * Un widget lo dibuja el lanzador, no la app: no ve el tema de la app ni
 * resuelve sus atributos. Por eso los iconos se pintan aquí, ya con su color,
 * y el fondo es la tinta de la isla de la voz, igual con tema claro u oscuro.
 */
object Widgets {

    /** Qué pidió el widget al abrir la app. */
    const val EXTRA_ACTION = "widget_action"
    const val ACTION_SEARCH = "search"
    const val ACTION_VOICE = "voice"
    const val ACTION_PLACE = "place"
    const val ACTION_TRIP = "trip"
    const val ACTION_ALERTS = "alerts"
    const val ACTION_ROUTE = "route"

    private const val EXTRA_PLACE_NAME = "widget_place_name"
    private const val EXTRA_PLACE_DETAIL = "widget_place_detail"
    private const val EXTRA_PLACE_LAT = "widget_place_lat"
    private const val EXTRA_PLACE_LON = "widget_place_lon"
    private const val EXTRA_ROUTE_ID = "widget_route_id"

    // Un código por destino: con el mismo, Android reutilizaría el PendingIntent y sus datos.
    const val REQUEST_SEARCH = 1
    const val REQUEST_VOICE = 2
    const val REQUEST_TRIP = 3
    const val REQUEST_ALERTS = 4
    const val REQUEST_TRIP_CANCEL = 5
    const val REQUEST_PLACE = 10
    const val REQUEST_ROUTE = 20
    const val REQUEST_MAP_ROUTE = 30

    /** Abre la app y le pide [action]. */
    fun open(
        context: Context,
        action: String,
        requestCode: Int,
        place: Place? = null,
        routeId: String? = null
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction("${context.packageName}.widget.$action")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_ACTION, action)
        if (routeId != null) intent.putExtra(EXTRA_ROUTE_ID, routeId)
        if (place != null) {
            intent.putExtra(EXTRA_PLACE_NAME, place.name)
                .putExtra(EXTRA_PLACE_DETAIL, place.detail)
                .putExtra(EXTRA_PLACE_LAT, place.latitude)
                .putExtra(EXTRA_PLACE_LON, place.longitude)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * Lo que el widget le pide al mapa, para mandárselo como resultado de
     * fragmento; `null` si el pedido no es para el mapa.
     */
    fun mapRequest(intent: Intent): Bundle? {
        val action = intent.getStringExtra(EXTRA_ACTION) ?: return null
        if (action == ACTION_ALERTS) return null
        return bundleOf(
            EXTRA_ACTION to action,
            EXTRA_PLACE_NAME to intent.getStringExtra(EXTRA_PLACE_NAME),
            EXTRA_PLACE_DETAIL to intent.getStringExtra(EXTRA_PLACE_DETAIL),
            EXTRA_PLACE_LAT to intent.getDoubleExtra(EXTRA_PLACE_LAT, Double.NaN),
            EXTRA_PLACE_LON to intent.getDoubleExtra(EXTRA_PLACE_LON, Double.NaN),
            EXTRA_ROUTE_ID to intent.getStringExtra(EXTRA_ROUTE_ID)
        )
    }

    /** La ruta que se tocó en el tablero, si el pedido trae una. */
    fun routeOf(request: Bundle): String? = request.getString(EXTRA_ROUTE_ID)

    /** El lugar al que se quiere ir, si el pedido trae uno. */
    fun placeOf(request: Bundle): Place? {
        val name = request.getString(EXTRA_PLACE_NAME) ?: return null
        val latitude = request.getDouble(EXTRA_PLACE_LAT, Double.NaN)
        val longitude = request.getDouble(EXTRA_PLACE_LON, Double.NaN)
        if (latitude.isNaN() || longitude.isNaN()) return null
        return Place(name, request.getString(EXTRA_PLACE_DETAIL).orEmpty(), latitude, longitude)
    }

    /**
     * El icono [icon] en [tint], sobre un círculo de [circle] si se da, ya
     * pintado: el lanzador no sabría colorear los vectores de la app.
     */
    fun icon(
        context: Context,
        @DrawableRes icon: Int,
        @ColorInt tint: Int,
        @ColorInt circle: Int? = null,
        sizeDp: Int = 42,
        insetRatio: Float = 0.24f
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (sizeDp * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (circle != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = circle }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        }
        val themed = ContextThemeWrapper(context, R.style.Theme_Expresdm)
        val drawable = AppCompatResources.getDrawable(themed, icon)?.mutate() ?: return bitmap
        DrawableCompat.setTint(drawable, tint)
        val inset = if (circle != null) (size * insetRatio).toInt() else 0
        drawable.setBounds(inset, inset, size - inset, size - inset)
        drawable.draw(canvas)
        return bitmap
    }

    /** Alto en dp con que el lanzador enseña el widget [id]. */
    fun heightDp(manager: AppWidgetManager, id: Int): Int {
        val options = manager.getAppWidgetOptions(id)
        val max = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (max > 0) max else options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    }

    /**
     * Ancho y alto en dp del widget [id] con el teléfono en vertical; [fallback]
     * si el lanzador aún no lo dijo.
     */
    fun sizeDp(context: Context, manager: AppWidgetManager, id: Int, fallback: Pair<Int, Int>): Pair<Int, Int> {
        val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val height = heightDp(manager, id)
        val scale = launcherScale(context)
        return (if (width > 0) (width * scale).toInt() else fallback.first) to
            (if (height > 0) (height * scale).toInt() else fallback.second)
    }

    /**
     * El lanzador de Honor (y el de Huawei) mide los widgets con la densidad
     * de fábrica de la pantalla, aunque el usuario haya cambiado el tamaño de
     * la pantalla en Ajustes: si la achicó, el widget es más grande de lo que
     * dice. Probado en un Honor con 320 de fábrica y 260 elegidos: dice 184 dp
     * de alto y caben 230. (DENSITY_DEVICE_STABLE no sirve: ahí dice 272.)
     */
    private fun launcherScale(context: Context): Float {
        val factory = factoryDensity() ?: return 1f
        val current = context.resources.displayMetrics.densityDpi
        if (factory <= current) return 1f
        val home = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName.orEmpty()
        return if (home.startsWith("com.hihonor.") || home.startsWith("com.huawei.")) factory / current.toFloat() else 1f
    }

    /** La densidad de fábrica de la pantalla, la que usa el lanzador de Honor; `null` si Android no la deja leer. */
    private fun factoryDensity(): Int? = try {
        @Suppress("PrivateApi")
        val properties = Class.forName("android.os.SystemProperties")
        val get = properties.getMethod("get", String::class.java)
        (get.invoke(null, "ro.sf.lcd_density") as? String)?.toIntOrNull()?.takeIf { it > 0 }
    } catch (e: ReflectiveOperationException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    /** Los micros que pasan a [NEAR_METERS] o menos de [latitude], [longitude], del más cercano al más lejano. */
    fun nearby(latitude: Double, longitude: Double): List<NearbyRoute> = try {
        NearbyRoutes.find(UserPosition(latitude, longitude)).routes.filter { it.distanceMeters <= NEAR_METERS }
    } catch (e: RuntimeException) {
        Log.w("Widgets", "No se pudieron medir las rutas cercanas", e)
        emptyList()
    }

    /** Unos diez minutos a pie. */
    const val NEAR_METERS = 800.0

    /**
     * Los micros que pasan cerca, uno por letra (la ida y la vuelta de una
     * ruta son el mismo micro), del más cercano al más lejano.
     */
    fun board(latitude: Double, longitude: Double): List<NearbyRoute> =
        nearby(latitude, longitude).distinctBy { it.route.letter }

    /** Minutos a pie hasta subir: al menos uno. */
    fun walkMinutes(meters: Double): Int =
        ceil(meters / NearbyRoutes.WALKING_METERS_PER_MINUTE).toInt().coerceAtLeast(1)

    /** El color de [route], el mismo de su insignia en la app. */
    fun color(context: Context, route: BusRoute): Int = context.getColor(RouteAccent.colorFor(route.accentIndex))

    /**
     * Dibuja en segundo plano: medir las rutas cercanas lleva su rato. Android
     * deja al receptor vivo hasta que acaba.
     */
    fun inBackground(receiver: BroadcastReceiver, block: () -> Unit) {
        val pending = receiver.goAsync()
        background.launch {
            try {
                block()
            } catch (e: Exception) {
                Log.w("Widgets", "No se pudo dibujar el widget", e)
            } finally {
                pending.finish()
            }
        }
    }

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Pide al lanzador que ponga el widget [name] (search, voice, trip,
     * alerts o map) en la pantalla de inicio; el lanzador pregunta antes. Sirve para
     * probarlos en lanzadores donde adb no llega a su menú de widgets.
     */
    fun requestPin(context: Context, name: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val provider = when (name) {
            "search" -> SearchWidget::class.java
            "voice" -> VoiceWidget::class.java
            "trip" -> TripWidget::class.java
            "alerts" -> AlertsWidget::class.java
            "map" -> MapWidget::class.java
            else -> return
        }
        val manager = AppWidgetManager.getInstance(context) ?: return
        if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context, provider), null, null)
    }

    /** Vuelve a dibujar, en segundo plano, todos los widgets de la clase [provider] que haya puestos. */
    fun update(context: Context, provider: Class<out AppWidgetProvider>) {
        background.launch {
            try {
                redraw(context, provider)
            } catch (e: Exception) {
                Log.w("Widgets", "No se pudo dibujar el widget", e)
            }
        }
    }

    /** Como [update], pero en este hilo: no llamarla desde el principal. */
    fun redraw(context: Context, provider: Class<out AppWidgetProvider>) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids.isEmpty()) return
        when (provider) {
            SearchWidget::class.java -> ids.forEach { SearchWidget.render(context, manager, it) }
            VoiceWidget::class.java -> ids.forEach { VoiceWidget.render(context, manager, it) }
            TripWidget::class.java -> ids.forEach { TripWidget.render(context, manager, it) }
            AlertsWidget::class.java -> ids.forEach { AlertsWidget.render(context, manager, it) }
            MapWidget::class.java -> ids.forEach { MapWidget.render(context, manager, it) }
        }
    }

    /**
     * Mientras la app está viva, los widgets siguen a lo que muestran: los
     * lugares guardados, el aviso de bajada y los avisos de la vía.
     */
    fun watch(app: Application) {
        try {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope.launch {
                SavedPlaceStore.get(app).favorites.drop(1).collect { update(app, SearchWidget::class.java) }
            }
            scope.launch {
                ArrivalAlarmService.state.map { TripWidget.shown(it) }.distinctUntilChanged().drop(1)
                    .collect { update(app, TripWidget::class.java) }
            }
            scope.launch {
                AlertRepository.alerts.drop(1).collect { update(app, AlertsWidget::class.java) }
            }
            scope.launch {
                RouteRepository.routes.drop(1).collect {
                    update(app, SearchWidget::class.java)
                    update(app, MapWidget::class.java)
                }
            }
            watchPosition(app)
        } catch (e: RuntimeException) {
            // Sin lanzador (pasa en las pruebas): la app sigue igual, sin widgets que mover.
            Log.w("Widgets", "No se pudieron vigilar los widgets", e)
        }
    }

    /** Lo que el tablero ya enseñó: no se redibuja hasta que el usuario se mueva [MOVED_METERS]. */
    private var boardDrawnAt: Pair<Double, Double>? = null
    private const val MOVED_METERS = 60.0

    /** Se guarda aquí para que Android no suelte el oyente (solo lo guarda débil). */
    private var positionListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** Cuando la app sabe que el usuario se movió, el tablero cambia de micros. */
    private fun watchPosition(app: Application) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            val here = LastPosition.get(app) ?: return@OnSharedPreferenceChangeListener
            val last = boardDrawnAt
            if (last != null && NearbyRoutes.distanceMeters(last.first, last.second, here.first, here.second) < MOVED_METERS) {
                return@OnSharedPreferenceChangeListener
            }
            boardDrawnAt = here
            update(app, SearchWidget::class.java)
            update(app, MapWidget::class.java)
        }
        positionListener = listener
        LastPosition.prefs(app).registerOnSharedPreferenceChangeListener(listener)
    }
}
