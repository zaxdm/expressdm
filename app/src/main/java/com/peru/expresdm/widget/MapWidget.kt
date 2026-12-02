package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews
import com.peru.expresdm.R
import com.peru.expresdm.data.GeoCoordinate
import com.peru.expresdm.data.NearbyRoute
import com.peru.expresdm.ui.LastPosition

/**
 * «Mapa de tus micros»: el plano claro de donde está el usuario, con los
 * recorridos de los micros que pasan cerca, cada uno en su color y con su
 * letra donde se sube. Abajo, la tarjeta del micro más cercano (tocarla abre
 * su ruta); arriba, la voz.
 *
 * Se redibuja como «Pasan cerca de ti»: cuando la app ve que el usuario se
 * movió y, si no, cada media hora.
 */
class MapWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.inBackground(this) { ids.forEach { render(context, manager, it) } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        Widgets.inBackground(this) { render(context, manager, id) }
    }

    companion object {
        /** Por debajo de este ancho la tarjeta dice solo los minutos. */
        private const val WIDE_DP = 220

        /** Cuántos recorridos se pintan: más, y el mapa se vuelve una maraña. */
        private const val MAX_LINES = 4

        private const val ZOOM = 16

        /** La plaza de Armas de Trujillo, para cuando aún no se sabe dónde está el usuario. */
        private val TRUJILLO = GeoCoordinate(-8.1116, -79.0299)

        /** Bloquea mientras dibuja el mapa y, si faltan calles, mientras las pide: fuera del hilo principal. */
        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val (width, height) = Widgets.sizeDp(context, manager, id, 320 to 180)
            val spec = spec(context, width, height)
            manager.updateAppWidget(id, build(context, width, spec))
            if (WidgetMap.fetchMissing(context, spec)) manager.updateAppWidget(id, build(context, width, spec))
        }

        fun spec(context: Context, widthDp: Int, heightDp: Int): WidgetMap.Spec {
            val here = LastPosition.get(context)
            val center = here?.let { GeoCoordinate(it.first, it.second) } ?: TRUJILLO
            val board = here?.let { Widgets.board(it.first, it.second) }.orEmpty()
            return WidgetMap.Spec(
                widthDp = widthDp,
                heightDp = heightDp,
                latitude = center.latitude,
                longitude = center.longitude,
                zoom = ZOOM,
                // El usuario arriba del centro: abajo va la tarjeta.
                focusX = 0.45f,
                focusY = 0.36f,
                lines = board.take(MAX_LINES).map { line(context, it) },
                pins = if (here == null) emptyList() else listOf(center to WidgetMap.Pin.YOU)
            )
        }

        private fun line(context: Context, item: NearbyRoute) = WidgetMap.Line(
            points = item.route.path ?: item.route.stops.map { GeoCoordinate(it.latitude, it.longitude) },
            color = Widgets.color(context, item.route),
            label = item.route.letter,
            badge = GeoCoordinate(item.boarding.latitude, item.boarding.longitude)
        )

        fun build(context: Context, widthDp: Int, spec: WidgetMap.Spec): RemoteViews {
            val wide = widthDp >= WIDE_DP
            val views = RemoteViews(context.packageName, R.layout.widget_map)
            views.setImageViewBitmap(R.id.widgetMapImage, WidgetMap.draw(context, spec))
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
            )
            views.setImageViewBitmap(R.id.widgetMapMic, WidgetArt.mic(context))
            views.setOnClickPendingIntent(
                R.id.widgetMapMic, Widgets.open(context, Widgets.ACTION_VOICE, Widgets.REQUEST_VOICE)
            )

            val here = LastPosition.get(context)
            val first = here?.let { Widgets.board(it.first, it.second).firstOrNull() }
            if (first == null) {
                views.setImageViewBitmap(
                    R.id.widgetMapDisk,
                    WidgetArt.iconDisk(context, R.drawable.ic_search, context.getColor(R.color.stone_900), 38)
                )
                views.setTextViewText(R.id.widgetMapTitle, context.getString(R.string.widget_search_title))
                views.setTextViewText(
                    R.id.widgetMapText,
                    context.getString(if (here == null) R.string.widget_board_empty_unknown else R.string.widget_board_empty_none)
                )
                return views
            }

            val minutes = Widgets.walkMinutes(first.distanceMeters)
            views.setImageViewBitmap(
                R.id.widgetMapDisk, WidgetArt.disk(context, first.route.letter, Widgets.color(context, first.route), 38)
            )
            if (wide) {
                views.setTextViewText(R.id.widgetMapTitle, context.getString(R.string.widget_map_title, minutes))
                views.setTextViewText(
                    R.id.widgetMapText, context.getString(R.string.widget_map_text, SearchWidget.splitCode(first.route.name).first, first.boarding.name)
                )
            } else {
                views.setTextViewText(R.id.widgetMapTitle, context.getString(R.string.widget_board_minutes, minutes))
                views.setTextViewText(R.id.widgetMapText, context.getString(R.string.widget_map_text_short, first.boarding.name))
            }
            views.setContentDescription(
                R.id.widgetMapCard,
                context.getString(R.string.widget_board_row_description, first.route.name, first.boarding.name, minutes)
            )
            views.setOnClickPendingIntent(
                R.id.widgetMapCard,
                Widgets.open(context, Widgets.ACTION_ROUTE, Widgets.REQUEST_MAP_ROUTE, routeId = first.route.id)
            )
            return views
        }
    }
}
