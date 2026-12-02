package com.peru.expresdm.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.ArrivalState
import com.peru.expresdm.tracking.ArrivalTarget
import com.peru.expresdm.ui.formatDistance
import kotlin.math.roundToInt

/**
 * «Viaje en curso»: con un aviso de bajada activo, el micro en la franja
 * amarilla con una X para dejar de vigilar y, debajo, dónde se baja uno,
 * cuánto falta en grande y la barra del camino hasta la parada. Sin viaje,
 * invita a planear uno.
 *
 * Lo que enseña sale del aviso de bajada ([ArrivalAlarmService.state]), que
 * solo existe mientras la app vive: si Android la cerró, no hay viaje.
 */
class TripWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.inBackground(this) { ids.forEach { render(context, manager, it) } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        Widgets.inBackground(this) { render(context, manager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CANCEL) {
            // Si la app ya no tenía el aviso, no hay nada que parar: solo se redibuja.
            ArrivalAlarmService.cancel(context)
            Widgets.inBackground(this) { Widgets.redraw(context, TripWidget::class.java) }
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        private const val ACTION_CANCEL = "com.peru.expresdm.widget.TRIP_CANCEL"

        /** La distancia se redibuja cada tanto, no con cada lectura del GPS. */
        private const val DISTANCE_STEP_METERS = 50

        /** Por debajo de este alto solo cabe una línea bajo la franja. */
        private const val SHORT_DP = 130

        /** Por debajo de este alto no cabe la barra del camino. */
        private const val TRACK_DP = 140

        /** Y por debajo de este, tampoco la búsqueda. */
        private const val SEARCH_DP = 200

        private const val PADDING_DP = 28

        /** La distancia a la que empezó el viaje, para la barra del camino. */
        private var start: Pair<ArrivalTarget, Double>? = null

        /** Lo que cambia lo que se ve: si no cambia, no se redibuja. */
        fun shown(state: ArrivalState): Any? = when {
            state.target != null -> Triple(
                state.target.stopName,
                state.target.routeName,
                state.distanceMeters?.let { (it / DISTANCE_STEP_METERS).roundToInt() }
            )
            state.arrivedAt != null -> state.arrivedAt.stopName
            else -> null
        }

        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val (width, height) = Widgets.sizeDp(context, manager, id, 320 to 150)
            manager.updateAppWidget(id, build(context, ArrivalAlarmService.state.value, width, height))
        }

        fun build(context: Context, state: ArrivalState, widthDp: Int, heightDp: Int): RemoteViews {
            val target = state.target
            val showsTrack = heightDp >= TRACK_DP
            val short = heightDp < SHORT_DP
            val views = RemoteViews(context.packageName, R.layout.widget_trip)
            val brand = ContextCompat.getColor(context, R.color.brand)
            val petrol = ContextCompat.getColor(context, R.color.petrol)
            val trackWidth = widthDp - PADDING_DP
            views.setViewVisibility(R.id.widgetTripCancel, View.GONE)
            views.setViewVisibility(R.id.widgetTripDistance, View.GONE)
            views.setViewVisibility(R.id.widgetTripBandText, View.GONE)
            views.setViewVisibility(R.id.widgetTripTrack, if (showsTrack) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widgetTripSearch, View.GONE)
            views.setViewVisibility(R.id.widgetTripTitle, View.VISIBLE)
            views.setViewVisibility(R.id.widgetTripText, View.VISIBLE)

            when {
                target != null -> {
                    val route = RouteRepository.byId(target.routeId)
                    val color = route?.let { Widgets.color(context, it) } ?: petrol
                    views.setImageViewBitmap(
                        R.id.widgetTripFlap,
                        route?.let { WidgetArt.disk(context, it.letter, color, 28) }
                            ?: WidgetArt.iconDisk(context, R.drawable.ic_arrival_alarm, petrol, 28)
                    )
                    views.setTextViewText(R.id.widgetTripEyebrow, context.getString(R.string.widget_trip_eyebrow, target.routeName))
                    views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_title, target.stopName))
                    val distance = state.distanceMeters
                    var progress = 0f
                    if (distance == null) {
                        views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_waiting))
                    } else {
                        views.setViewVisibility(R.id.widgetTripDistance, View.VISIBLE)
                        views.setTextViewText(R.id.widgetTripDistance, context.formatDistance(distance))
                        if (short) {
                            views.setViewVisibility(R.id.widgetTripTitle, View.GONE)
                            views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_to_go_stop, target.stopName))
                        } else {
                            views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_to_go))
                        }
                        val first = start?.takeIf { it.first == target }?.second ?: distance.also { start = target to it }
                        if (first > 0) progress = ((first - distance) / first).toFloat().coerceIn(0.04f, 1f)
                    }
                    if (showsTrack) views.setImageViewBitmap(R.id.widgetTripTrack, WidgetArt.track(context, trackWidth, color, progress))
                    views.setViewVisibility(R.id.widgetTripCancel, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widgetTripCancel,
                        Widgets.icon(
                            context, R.drawable.ic_close, brand,
                            ContextCompat.getColor(context, R.color.widget_band_text), sizeDp = 34, insetRatio = 0.3f
                        )
                    )
                    views.setOnClickPendingIntent(R.id.widgetTripCancel, cancelIntent(context))
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_TRIP, Widgets.REQUEST_TRIP)
                    )
                }

                state.arrivedAt != null -> {
                    views.setImageViewBitmap(
                        R.id.widgetTripFlap, WidgetArt.iconDisk(context, R.drawable.alertas_ic_check, petrol, 28)
                    )
                    views.setTextViewText(R.id.widgetTripEyebrow, context.getString(R.string.widget_trip_arrived_eyebrow))
                    views.setTextViewText(
                        R.id.widgetTripTitle, context.getString(R.string.widget_trip_arrived_title, state.arrivedAt.stopName)
                    )
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_arrived_text))
                    if (showsTrack) views.setImageViewBitmap(R.id.widgetTripTrack, WidgetArt.track(context, trackWidth, petrol, 1f))
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
                    )
                }

                else -> {
                    start = null
                    views.setImageViewBitmap(R.id.widgetTripFlap, WidgetArt.mark(context))
                    views.setTextViewText(R.id.widgetTripEyebrow, context.getString(R.string.widget_trip_idle_eyebrow))
                    views.setViewVisibility(R.id.widgetTripBandText, View.VISIBLE)
                    views.setTextViewText(R.id.widgetTripBandText, context.getString(R.string.widget_trip_idle_band))
                    views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_idle_title))
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_idle_text))
                    if (short) views.setViewVisibility(R.id.widgetTripText, View.GONE)
                    if (showsTrack) views.setImageViewBitmap(R.id.widgetTripTrack, WidgetArt.track(context, trackWidth, brand, null))
                    if (heightDp >= SEARCH_DP) {
                        views.setViewVisibility(R.id.widgetTripSearch, View.VISIBLE)
                        views.setImageViewBitmap(
                            R.id.widgetTripSearchIcon,
                            Widgets.icon(context, R.drawable.ic_search, ContextCompat.getColor(context, R.color.widget_pill_accent), sizeDp = 18)
                        )
                    }
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
                    )
                }
            }
            return views
        }

        /** La X avisa a este mismo widget, que corta el aviso sin abrir la app. */
        private fun cancelIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            Widgets.REQUEST_TRIP_CANCEL,
            Intent(ACTION_CANCEL).setComponent(ComponentName(context, TripWidget::class.java)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
