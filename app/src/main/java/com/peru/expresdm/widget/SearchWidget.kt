package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R
import com.peru.expresdm.data.SavedPlaceStore
import com.peru.expresdm.ui.SavedPlaceStyle

/**
 * «¿A dónde vas?» en la pantalla de inicio. Tocarlo abre el buscador del
 * viaje; el micro, a Subo escuchando. Si se le da altura (4×2), enseña además
 * los lugares guardados: un toque y la app ya calcula cómo llegar.
 */
class SearchWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        render(context, manager, id)
    }

    companion object {
        private const val MAX_PLACES = 4

        /** Por debajo de este alto solo cabe el buscador. */
        private const val TALL_DP = 100

        private val PLACE_IDS = intArrayOf(R.id.widgetPlace0, R.id.widgetPlace1, R.id.widgetPlace2, R.id.widgetPlace3)
        private val ICON_IDS =
            intArrayOf(R.id.widgetPlaceIcon0, R.id.widgetPlaceIcon1, R.id.widgetPlaceIcon2, R.id.widgetPlaceIcon3)
        private val LABEL_IDS =
            intArrayOf(R.id.widgetPlaceLabel0, R.id.widgetPlaceLabel1, R.id.widgetPlaceLabel2, R.id.widgetPlaceLabel3)

        fun render(context: Context, manager: AppWidgetManager, id: Int) =
            manager.updateAppWidget(id, build(context, tall = Widgets.heightDp(manager, id) >= TALL_DP))

        /** Con [tall] caben los lugares guardados debajo del buscador. */
        fun build(context: Context, tall: Boolean): RemoteViews {
            val brand = ContextCompat.getColor(context, R.color.brand)
            val onBrand = ContextCompat.getColor(context, R.color.on_brand)
            val tile = ContextCompat.getColor(context, R.color.ink_800)
            val white = ContextCompat.getColor(context, R.color.white)

            val views = RemoteViews(context.packageName, R.layout.widget_search)
            views.setImageViewBitmap(R.id.widgetSearchIcon, Widgets.icon(context, R.drawable.ic_search, onBrand, brand))
            views.setImageViewBitmap(R.id.widgetMic, Widgets.icon(context, R.drawable.ic_mic, white, tile))
            views.setOnClickPendingIntent(
                R.id.widgetSearch, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
            )
            views.setOnClickPendingIntent(
                R.id.widgetMic, Widgets.open(context, Widgets.ACTION_VOICE, Widgets.REQUEST_VOICE)
            )

            val favorites = SavedPlaceStore.get(context).favorites.value.take(MAX_PLACES)
            views.setViewVisibility(R.id.widgetPlaces, if (tall && favorites.isNotEmpty()) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widgetPlacesEmpty, if (tall && favorites.isEmpty()) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widgetPlacesEmpty, Widgets.open(context, Widgets.ACTION_SEARCH, Widgets.REQUEST_SEARCH)
            )
            PLACE_IDS.forEachIndexed { index, viewId ->
                val favorite = favorites.getOrNull(index)
                views.setViewVisibility(viewId, if (favorite == null) View.GONE else View.VISIBLE)
                if (favorite == null) return@forEachIndexed
                // «Otro» no dice nada: ahí se ve el nombre del sitio.
                val label = if (favorite.kind == SavedPlaceStore.Kind.OTHER) {
                    favorite.place.name
                } else {
                    context.getString(SavedPlaceStyle.label(favorite.kind))
                }
                views.setImageViewBitmap(
                    ICON_IDS[index], Widgets.icon(context, SavedPlaceStyle.icon(favorite.kind), brand, sizeDp = 22)
                )
                views.setTextViewText(LABEL_IDS[index], label)
                views.setContentDescription(viewId, label)
                views.setOnClickPendingIntent(
                    viewId,
                    Widgets.open(context, Widgets.ACTION_PLACE, Widgets.REQUEST_PLACE + index, favorite.place)
                )
            }
            return views
        }
    }
}
