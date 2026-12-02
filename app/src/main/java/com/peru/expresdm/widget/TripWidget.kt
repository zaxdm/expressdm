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
import com.peru.expresdm.data.GeoCoordinate
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.ArrivalState
import com.peru.expresdm.tracking.ArrivalTarget
import com.peru.expresdm.ui.LastPosition
import com.peru.expresdm.ui.formatDistance
import kotlin.math.roundToInt

/**
 * «Viaje en curso», sobre el mapa claro: con un aviso de bajada activo, el
 * recorrido del micro y la parada donde bajarse, cuánto falta en grande y la
 * barra del camino, con una X para dejar de vigilar. Sin viaje, el mapa de
 * donde está el usuario y la invitación a planear uno.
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

        /** Desde este ancho la tarjeta va a la izquierda y el mapa se ve a la derecha. */
        private const val SIDE_DP = 280

        /** Lo que queda de mapa a la derecha de la tarjeta, y sus márgenes y relleno. */
        private const val MAP_SIDE_DP = 130
        private const val CARD_MARGIN_DP = 9
        private const val CARD_PADDING_DP = 26

        /** Por debajo de este alto no cabe la línea de arriba de la tarjeta. */
        private const val SHORT_DP = 130

        /** La plaza de Armas de Trujillo, para cuando aún no se sabe dónde está el usuario. */
        private val TRUJILLO = GeoCoordinate(-8.1116, -79.0299)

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

        /** Bloquea mientras dibuja el mapa y, si faltan calles, mientras las pide: fuera del hilo principal. */
        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val (width, height) = Widgets.sizeDp(context, manager, id, 320 to 110)
            val state = ArrivalAlarmService.state.value
            val spec = spec(context, state, width, height)
            manager.updateAppWidget(id, build(context, state, width, height, spec))
            if (WidgetMap.fetchMissing(context, spec)) manager.updateAppWidget(id, build(context, state, width, height, spec))
        }

        /** El mapa: con viaje, la parada y el recorrido; sin él, donde está el usuario. */
        fun spec(context: Context, state: ArrivalState, widthDp: Int, heightDp: Int): WidgetMap.Spec {
            val side = widthDp >= SIDE_DP
            // El punto que importa va en medio del mapa que la tarjeta deja ver.
            val focusX = if (side) 1f - (MAP_SIDE_DP / 2f + CARD_MARGIN_DP) / widthDp else 0.5f
            val focusY = if (side) 0.5f else 0.3f
            val target = state.target ?: state.arrivedAt
            if (target != null) {
                val route = RouteRepository.byId(target.routeId)
                val stop = GeoCoordinate(target.latitude, target.longitude)
                val lines = route?.let {
                    listOf(
                        WidgetMap.Line(
                            points = it.path ?: it.stops.map { s -> GeoCoordinate(s.latitude, s.longitude) },
                            color = Widgets.color(context, it)
                        )
                    )
                }.orEmpty()
                return WidgetMap.Spec(
                    widthDp, heightDp, stop.latitude, stop.longitude, zoom = 15,
                    focusX = focusX, focusY = focusY, lines = lines, pins = listOf(stop to WidgetMap.Pin.STOP)
                )
            }
            val here = LastPosition.get(context)
            val center = here?.let { GeoCoordinate(it.first, it.second) } ?: TRUJILLO
            return WidgetMap.Spec(
                widthDp, heightDp, center.latitude, center.longitude, zoom = 16,
                focusX = focusX, focusY = focusY,
                pins = if (here == null) emptyList() else listOf(center to WidgetMap.Pin.YOU)
            )
        }

        fun build(
            context: Context,
            state: ArrivalState,
            widthDp: Int,
            heightDp: Int,
            spec: WidgetMap.Spec = spec(context, state, widthDp, heightDp)
        ): RemoteViews {
            val side = widthDp >= SIDE_DP
            val short = heightDp < SHORT_DP
            val views = RemoteViews(context.packageName, if (side) R.layout.widget_trip else R.layout.widget_trip_stack)
            views.setImageViewBitmap(R.id.widgetTripMap, WidgetMap.draw(context, spec))
            val trackWidth = widthDp - 2 * CARD_MARGIN_DP - CARD_PADDING_DP - if (side) MAP_SIDE_DP - CARD_MARGIN_DP else 0
            val petrol = ContextCompat.getColor(context, R.color.petrol)
            val target = state.target
            views.setViewVisibility(R.id.widgetTripEyebrow, if (short) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widgetTripTitle, View.GONE)
            views.setViewVisibility(R.id.widgetTripDistance, View.GONE)
            views.setViewVisibility(R.id.widgetTripCancel, View.GONE)

            when {
                target != null -> {
                    val route = RouteRepository.byId(target.routeId)
                    val color = route?.let { Widgets.color(context, it) } ?: petrol
                    views.setTextViewText(
                        R.id.widgetTripEyebrow,
                        context.getString(R.string.widget_trip_eyebrow, route?.letter?.let { context.getString(R.string.widget_trip_route_letter, it) } ?: target.routeName)
                    )
                    val distance = state.distanceMeters
                    var progress = 0f
                    if (distance == null) {
                        views.setViewVisibility(R.id.widgetTripTitle, View.VISIBLE)
                        views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_title, target.stopName))
                        views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_waiting))
                    } else {
                        views.setViewVisibility(R.id.widgetTripDistance, View.VISIBLE)
                        views.setTextViewText(R.id.widgetTripDistance, context.formatDistance(distance))
                        views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_to_go_stop, target.stopName))
                        val first = start?.takeIf { it.first == target }?.second ?: distance.also { start = target to it }
                        if (first > 0) progress = ((first - distance) / first).toFloat().coerceIn(0.04f, 1f)
                    }
                    views.setImageViewBitmap(R.id.widgetTripTrack, WidgetArt.track(context, trackWidth, color, progress))
                    views.setViewVisibility(R.id.widgetTripCancel, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widgetTripCancel,
                        Widgets.icon(
                            context, R.drawable.ic_close, ContextCompat.getColor(context, R.color.brand),
                            ContextCompat.getColor(context, R.color.stone_900), sizeDp = 34, insetRatio = 0.3f
                        )
                    )
                    views.setOnClickPendingIntent(R.id.widgetTripCancel, cancelIntent(context))
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_TRIP, Widgets.REQUEST_TRIP)
                    )
                }

                state.arrivedAt != null -> {
                    views.setTextViewText(R.id.widgetTripEyebrow, context.getString(R.string.widget_trip_arrived_eyebrow))
                    views.setViewVisibility(R.id.widgetTripTitle, View.VISIBLE)
                    views.setTextViewText(
                        R.id.widgetTripTitle, context.getString(R.string.widget_trip_arrived_title, state.arrivedAt.stopName)
                    )
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_arrived_text))
                    views.setImageViewBitmap(R.id.widgetTripTrack, WidgetArt.track(context, trackWidth, petrol, 1f))
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
                    )
                }

                else -> {
                    start = null
                    views.setTextViewText(R.id.widgetTripEyebrow, context.getString(R.string.widget_trip_idle_eyebrow))
                    views.setViewVisibility(R.id.widgetTripTitle, View.VISIBLE)
                    views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_idle_title))
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_idle_text))
                    views.setImageViewBitmap(
                        R.id.widgetTripTrack,
                        WidgetArt.track(context, trackWidth, ContextCompat.getColor(context, R.color.brand), null)
                    )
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
