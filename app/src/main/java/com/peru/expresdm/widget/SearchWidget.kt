package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R
import com.peru.expresdm.data.NearbyRoute
import com.peru.expresdm.data.SavedPlaceStore
import com.peru.expresdm.ui.LastPosition
import com.peru.expresdm.ui.SavedPlaceStyle

/**
 * «Pasan cerca de ti»: un letrero de paradero con los micros que pasan cerca
 * del usuario. Cada fila dice qué micro (su letra en un disco de su color),
 * dónde se sube y a cuántos minutos a pie; tocarla abre esa ruta. Al pie,
 * «¿A dónde vas?» y los lugares guardados.
 *
 * Responde «¿qué micro tomo aquí?» sin abrir la app. Se redibuja cuando la
 * app ve que el usuario se movió y, si no, cada media hora.
 */
class SearchWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.inBackground(this) { ids.forEach { render(context, manager, it) } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        Widgets.inBackground(this) { render(context, manager, id) }
    }

    companion object {
        /** Por debajo de este ancho no caben la calle ni los lugares. */
        private const val WIDE_DP = 220

        /** Alto de la franja, de cada fila y de la búsqueda (con sus márgenes), en dp. */
        private const val HEADER_DP = 52
        private const val ROW_DP = 50
        private const val SEARCH_DP = 62
        private const val PADDING_DP = 8

        private const val MAX_PLACES = 3

        private val ROW_IDS = intArrayOf(R.id.widgetRow0, R.id.widgetRow1, R.id.widgetRow2, R.id.widgetRow3)
        private val FLAP_IDS = intArrayOf(R.id.widgetRowFlap0, R.id.widgetRowFlap1, R.id.widgetRowFlap2, R.id.widgetRowFlap3)
        private val NAME_IDS = intArrayOf(R.id.widgetRowName0, R.id.widgetRowName1, R.id.widgetRowName2, R.id.widgetRowName3)
        private val STREET_IDS =
            intArrayOf(R.id.widgetRowStreet0, R.id.widgetRowStreet1, R.id.widgetRowStreet2, R.id.widgetRowStreet3)
        private val MINUTES_IDS =
            intArrayOf(R.id.widgetRowMinutes0, R.id.widgetRowMinutes1, R.id.widgetRowMinutes2, R.id.widgetRowMinutes3)
        private val UNIT_IDS = intArrayOf(R.id.widgetRowUnit0, R.id.widgetRowUnit1, R.id.widgetRowUnit2, R.id.widgetRowUnit3)
        private val PLACE_IDS = intArrayOf(R.id.widgetPlace0, R.id.widgetPlace1, R.id.widgetPlace2)

        /** Bloquea mientras mide las rutas cercanas: fuera del hilo principal. */
        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val (width, height) = Widgets.sizeDp(context, manager, id, 320 to 230)
            manager.updateAppWidget(id, build(context, width, height))
        }

        /** Cuántas ranuras caben y si queda sitio para la fila de búsqueda. */
        fun layoutFor(heightDp: Int, wantsSearch: Boolean = true): Pair<Int, Boolean> {
            var free = heightDp - PADDING_DP - HEADER_DP
            // La búsqueda solo va si aun así queda sitio para un micro.
            val search = wantsSearch && free >= SEARCH_DP + ROW_DP
            if (search) free -= SEARCH_DP
            return (free / ROW_DP).coerceIn(1, ROW_IDS.size) to search
        }

        fun build(context: Context, widthDp: Int, heightDp: Int): RemoteViews {
            val wide = widthDp >= WIDE_DP
            // Estrecho (2×2) la búsqueda no cabe entera: se busca tocando el tablero.
            val (slots, search) = layoutFor(heightDp, wantsSearch = wide)
            val views = RemoteViews(context.packageName, R.layout.widget_search)
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
            )
            views.setImageViewBitmap(R.id.widgetBoardMark, WidgetArt.mark(context))
            views.setImageViewBitmap(R.id.widgetMic, WidgetArt.mic(context))
            views.setOnClickPendingIntent(R.id.widgetMic, Widgets.open(context, Widgets.ACTION_VOICE, Widgets.REQUEST_VOICE))

            val here = LastPosition.get(context)
            val board = here?.let { Widgets.board(it.first, it.second) }.orEmpty()
            views.setTextViewText(
                R.id.widgetBoardTitle,
                context.getString(if (here == null) R.string.widget_board_title_unknown else R.string.widget_board_title)
            )
            views.setViewVisibility(R.id.widgetBoardSubtitle, if (wide) View.VISIBLE else View.GONE)
            views.setInt(R.id.widgetBoardTitle, "setMaxLines", if (wide) 1 else 2)
            views.setTextViewTextSize(R.id.widgetBoardTitle, TypedValue.COMPLEX_UNIT_SP, if (wide) 15f else 13f)
            views.setTextViewText(
                R.id.widgetBoardSubtitle,
                if (board.isEmpty()) {
                    context.getString(R.string.widget_board_subtitle_empty)
                } else {
                    context.resources.getQuantityString(R.plurals.widget_board_subtitle, board.size, board.size)
                }
            )

            ROW_IDS.forEachIndexed { index, rowId ->
                val item = board.getOrNull(index)?.takeIf { index < slots }
                views.setViewVisibility(rowId, if (item == null) View.GONE else View.VISIBLE)
                if (item != null) fillRow(context, views, index, item, wide)
            }
            views.setViewVisibility(R.id.widgetBoardEmpty, if (board.isEmpty()) View.VISIBLE else View.GONE)
            views.setTextViewText(
                R.id.widgetBoardEmpty,
                context.getString(if (here == null) R.string.widget_board_empty_unknown else R.string.widget_board_empty_none)
            )

            views.setViewVisibility(R.id.widgetSearchRow, if (search) View.VISIBLE else View.GONE)
            views.setImageViewBitmap(
                R.id.widgetSearchIcon,
                Widgets.icon(context, R.drawable.ic_search, ContextCompat.getColor(context, R.color.widget_pill_accent), sizeDp = 18)
            )
            views.setOnClickPendingIntent(
                R.id.widgetSearchRow, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
            )
            fillPlaces(context, views, show = search)
            return views
        }

        private fun fillRow(context: Context, views: RemoteViews, index: Int, item: NearbyRoute, wide: Boolean) {
            val route = item.route
            views.setImageViewBitmap(FLAP_IDS[index], WidgetArt.disk(context, route.letter, Widgets.color(context, route)))
            // Estrecho no cabe el nombre: la letra ya dice qué micro es.
            views.setViewVisibility(NAME_IDS[index], if (wide) View.VISIBLE else View.GONE)
            views.setTextViewText(NAME_IDS[index], route.name)
            views.setViewVisibility(STREET_IDS[index], if (wide) View.VISIBLE else View.GONE)
            views.setTextViewText(STREET_IDS[index], context.getString(R.string.widget_board_boards, item.boarding.name))
            val minutes = Widgets.walkMinutes(item.distanceMeters)
            // Estrecho no cabe «min a pie» debajo: va al lado, más corto.
            views.setViewVisibility(UNIT_IDS[index], if (wide) View.VISIBLE else View.GONE)
            views.setTextViewText(
                MINUTES_IDS[index],
                if (wide) minutes.toString() else context.getString(R.string.widget_board_minutes_short, minutes)
            )
            views.setTextViewTextSize(MINUTES_IDS[index], TypedValue.COMPLEX_UNIT_SP, if (wide) 22f else 15f)
            views.setContentDescription(
                ROW_IDS[index],
                context.getString(R.string.widget_board_row_description, route.name, item.boarding.name, minutes)
            )
            views.setOnClickPendingIntent(
                ROW_IDS[index],
                Widgets.open(context, Widgets.ACTION_ROUTE, Widgets.REQUEST_ROUTE + index, routeId = route.id)
            )
        }

        private fun fillPlaces(context: Context, views: RemoteViews, show: Boolean) {
            // Del color de la píldora, sobre el círculo de su contraste: se lee de día y de noche.
            val ink = ContextCompat.getColor(context, R.color.widget_pill)
            val favorites = if (show) SavedPlaceStore.get(context).favorites.value.take(MAX_PLACES) else emptyList()
            PLACE_IDS.forEachIndexed { index, viewId ->
                val favorite = favorites.getOrNull(index)
                views.setViewVisibility(viewId, if (favorite == null) View.GONE else View.VISIBLE)
                if (favorite == null) return@forEachIndexed
                // «Otro» no dice nada: ahí se dice el nombre del sitio.
                val label = if (favorite.kind == SavedPlaceStore.Kind.OTHER) {
                    favorite.place.name
                } else {
                    context.getString(SavedPlaceStyle.label(favorite.kind))
                }
                views.setImageViewBitmap(viewId, Widgets.icon(context, SavedPlaceStyle.icon(favorite.kind), ink, sizeDp = 18))
                views.setContentDescription(viewId, label)
                views.setOnClickPendingIntent(
                    viewId,
                    Widgets.open(context, Widgets.ACTION_PLACE, Widgets.REQUEST_PLACE + index, favorite.place)
                )
            }
        }
    }
}
