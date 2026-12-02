package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R
import com.peru.expresdm.data.AlertRepository
import com.peru.expresdm.data.AlertRules
import com.peru.expresdm.data.NearbyRoutes
import com.peru.expresdm.data.RoadAlert
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.data.net.ApiClient
import com.peru.expresdm.ui.AlertStyle
import com.peru.expresdm.ui.LastPosition
import com.peru.expresdm.ui.formatDistance
import com.peru.expresdm.ui.formatTimeAgo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * «Avisos cerca de ti»: los últimos avisos de la vía alrededor del último
 * sitio donde se usó la app, del más nuevo al más viejo. Cuántos se ven
 * depende del alto que se le dé (hasta tres).
 *
 * Se redibuja cuando llegan avisos nuevos con la app viva y, cada media hora,
 * los pide al servidor él mismo.
 */
class AlertsWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
        refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        render(context, manager, id)
    }

    /** Pide los avisos al servidor; al volver, el widget se redibuja con lo que haya. */
    private fun refresh(context: Context) {
        val (latitude, longitude) = LastPosition.get(context) ?: return
        if (!ApiClient.isConfigured) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AlertRepository.init(app)
                withTimeoutOrNull(REFRESH_TIMEOUT_MS) { AlertRepository.refresh(latitude, longitude) }
                withContext(Dispatchers.Main) { Widgets.update(app, AlertsWidget::class.java) }
            } catch (e: Exception) {
                Log.w("AlertsWidget", "No se pudieron pedir los avisos", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Un receptor tiene unos 10 s antes de que Android lo dé por colgado. */
        private const val REFRESH_TIMEOUT_MS = 8_000L

        /** Lo que se considera "cerca" del último sitio donde se usó la app. */
        private const val NEARBY_METERS = 3_000.0

        /** Alto de la cabecera y de cada fila, en dp, para saber cuántas caben. */
        private const val HEADER_DP = 46
        private const val ROW_DP = 44

        private val ROW_IDS = intArrayOf(R.id.widgetAlert0, R.id.widgetAlert1, R.id.widgetAlert2)
        private val ICON_IDS = intArrayOf(R.id.widgetAlertIcon0, R.id.widgetAlertIcon1, R.id.widgetAlertIcon2)
        private val TITLE_IDS = intArrayOf(R.id.widgetAlertTitle0, R.id.widgetAlertTitle1, R.id.widgetAlertTitle2)
        private val TEXT_IDS = intArrayOf(R.id.widgetAlertText0, R.id.widgetAlertText1, R.id.widgetAlertText2)

        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val rows = ((Widgets.heightDp(manager, id) - HEADER_DP) / ROW_DP).coerceIn(1, ROW_IDS.size)
            manager.updateAppWidget(id, build(context, rows))
        }

        /** El widget con hasta [rows] avisos, los que quepan en su alto. */
        fun build(context: Context, rows: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_alerts)
            views.setImageViewBitmap(
                R.id.widgetAlertsIcon,
                Widgets.icon(context, R.drawable.ic_nav_alerts, ContextCompat.getColor(context, R.color.brand), sizeDp = 22)
            )
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_ALERTS, Widgets.REQUEST_ALERTS)
            )

            val here = LastPosition.get(context)
            val now = System.currentTimeMillis()
            val shown = if (here == null) {
                emptyList()
            } else {
                AlertRules.active(AlertRepository.alerts.value, now)
                    .map { it to NearbyRoutes.distanceMeters(here.first, here.second, it.latitude, it.longitude) }
                    .filter { (_, distance) -> distance <= NEARBY_METERS }
                    .take(rows)
            }

            ROW_IDS.forEachIndexed { index, rowId ->
                val item = shown.getOrNull(index)
                views.setViewVisibility(rowId, if (item == null) View.GONE else View.VISIBLE)
                if (item != null) fillRow(context, views, index, item.first, item.second, now)
            }
            views.setViewVisibility(R.id.widgetAlertsEmpty, if (shown.isEmpty()) View.VISIBLE else View.GONE)
            views.setTextViewText(
                R.id.widgetAlertsEmpty,
                context.getString(if (here == null) R.string.widget_alerts_no_location else R.string.widget_alerts_empty)
            )
            return views
        }

        private fun fillRow(
            context: Context,
            views: RemoteViews,
            index: Int,
            alert: RoadAlert,
            distanceMeters: Double,
            now: Long
        ) {
            views.setImageViewBitmap(
                ICON_IDS[index],
                Widgets.icon(
                    context,
                    AlertStyle.icon(alert.type),
                    ContextCompat.getColor(context, R.color.white),
                    ContextCompat.getColor(context, AlertStyle.color(alert.type)),
                    sizeDp = 32
                )
            )
            // «Micro lleno · Línea B»: el micro del que habla, si lo dijo quien avisó.
            val route = alert.routeId?.let { RouteRepository.byId(it)?.name }
            val type = context.getString(AlertStyle.label(alert.type))
            views.setTextViewText(TITLE_IDS[index], listOfNotNull(type, route).joinToString(" · "))
            val minutes = ((now - alert.createdAt) / 60_000L).coerceAtLeast(0)
            views.setTextViewText(
                TEXT_IDS[index],
                listOfNotNull(
                    alert.placeName?.takeIf { it.isNotBlank() },
                    context.getString(R.string.widget_alert_distance, context.formatDistance(distanceMeters)),
                    context.formatTimeAgo(minutes)
                ).joinToString(" · ")
            )
        }
    }
}
