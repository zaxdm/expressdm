package com.peru.expresdm.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.ArrivalState
import com.peru.expresdm.ui.formatDistance
import kotlin.math.roundToInt

/**
 * «Viaje en curso»: con un aviso de bajada activo, dónde se baja uno y cuánto
 * falta, y una X para dejar de vigilar. Sin viaje, invita a planear uno.
 *
 * Lo que enseña sale del aviso de bajada ([ArrivalAlarmService.state]), que
 * solo existe mientras la app vive: si Android la cerró, no hay viaje.
 */
class TripWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CANCEL) {
            // Si la app ya no tenía el aviso, no hay nada que parar: solo se redibuja.
            ArrivalAlarmService.cancel(context)
            Widgets.update(context, TripWidget::class.java)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        private const val ACTION_CANCEL = "com.peru.expresdm.widget.TRIP_CANCEL"

        /** La distancia se redibuja cada tanto, no con cada lectura del GPS. */
        private const val DISTANCE_STEP_METERS = 50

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

        fun render(context: Context, manager: AppWidgetManager, id: Int) = manager.updateAppWidget(id, build(context))

        fun build(context: Context): RemoteViews {
            val state = ArrivalAlarmService.state.value
            val target = state.target
            val views = RemoteViews(context.packageName, R.layout.widget_trip)
            val brand = ContextCompat.getColor(context, R.color.brand)
            val onBrand = ContextCompat.getColor(context, R.color.on_brand)
            val tile = ContextCompat.getColor(context, R.color.ink_800)
            val white = ContextCompat.getColor(context, R.color.white)

            when {
                target != null -> {
                    views.setImageViewBitmap(
                        R.id.widgetTripIcon, Widgets.icon(context, R.drawable.ic_arrival_alarm, onBrand, brand)
                    )
                    views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_title, target.stopName))
                    val distance = state.distanceMeters
                    views.setTextViewText(
                        R.id.widgetTripText,
                        if (distance == null) {
                            context.getString(R.string.arrival_notification_tracking_waiting, target.routeName)
                        } else {
                            context.getString(
                                R.string.arrival_notification_tracking_text, target.routeName, context.formatDistance(distance)
                            )
                        }
                    )
                    views.setViewVisibility(R.id.widgetTripCancel, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widgetTripCancel, Widgets.icon(context, R.drawable.ic_close, white, tile, sizeDp = 34)
                    )
                    views.setOnClickPendingIntent(R.id.widgetTripCancel, cancelIntent(context))
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_TRIP, Widgets.REQUEST_TRIP)
                    )
                }

                state.arrivedAt != null -> {
                    views.setImageViewBitmap(
                        R.id.widgetTripIcon, Widgets.icon(context, R.drawable.ic_place, onBrand, brand)
                    )
                    views.setTextViewText(
                        R.id.widgetTripTitle, context.getString(R.string.widget_trip_arrived_title, state.arrivedAt.stopName)
                    )
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_arrived_text))
                    views.setViewVisibility(R.id.widgetTripCancel, View.GONE)
                    views.setOnClickPendingIntent(
                        R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
                    )
                }

                else -> {
                    views.setImageViewBitmap(
                        R.id.widgetTripIcon, Widgets.icon(context, R.drawable.ic_arrival_alarm, brand, tile)
                    )
                    views.setTextViewText(R.id.widgetTripTitle, context.getString(R.string.widget_trip_idle_title))
                    views.setTextViewText(R.id.widgetTripText, context.getString(R.string.widget_trip_idle_text))
                    views.setViewVisibility(R.id.widgetTripCancel, View.GONE)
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
