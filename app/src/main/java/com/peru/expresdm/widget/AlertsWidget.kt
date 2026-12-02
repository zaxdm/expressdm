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
import kotlinx.coroutines.runBlocking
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
        Widgets.inBackground(this) {
            ids.forEach { render(context, manager, it) }
            refresh(context)
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        Widgets.inBackground(this) { render(context, manager, id) }
    }

    /** Pide los avisos al servidor y redibuja con lo que haya. Bloquea: fuera del hilo principal. */
    private fun refresh(context: Context) {
        val (latitude, longitude) = LastPosition.get(context) ?: return
        if (!ApiClient.isConfigured) return
        val app = context.applicationContext
        try {
            AlertRepository.init(app)
            runBlocking { withTimeoutOrNull(REFRESH_TIMEOUT_MS) { AlertRepository.refresh(latitude, longitude) } }
            Widgets.redraw(app, AlertsWidget::class.java)
        } catch (e: Exception) {
            Log.w("AlertsWidget", "No se pudieron pedir los avisos", e)
        }
    }

    companion object {
        /** Un receptor tiene unos 10 s antes de que Android lo dé por colgado. */
        private const val REFRESH_TIMEOUT_MS = 8_000L

        /** Lo que se considera "cerca" del último sitio donde se usó la app. */
        private const val NEARBY_METERS = 3_000.0

        /** Alto de la cabecera y de cada ranura, en dp, para saber cuántas caben. */
        private const val HEADER_DP = 60
        private const val ROW_DP = 50
        private const val REPORT_DP = 62

        private val ROW_IDS = intArrayOf(R.id.widgetAlert0, R.id.widgetAlert1, R.id.widgetAlert2)
        private val ICON_IDS = intArrayOf(R.id.widgetAlertIcon0, R.id.widgetAlertIcon1, R.id.widgetAlertIcon2)
        private val TITLE_IDS = intArrayOf(R.id.widgetAlertTitle0, R.id.widgetAlertTitle1, R.id.widgetAlertTitle2)
        private val TEXT_IDS = intArrayOf(R.id.widgetAlertText0, R.id.widgetAlertText1, R.id.widgetAlertText2)
        private val AGO_IDS = intArrayOf(R.id.widgetAlertAgo0, R.id.widgetAlertAgo1, R.id.widgetAlertAgo2)
        private val UNIT_IDS = intArrayOf(R.id.widgetAlertUnit0, R.id.widgetAlertUnit1, R.id.widgetAlertUnit2)

        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val (_, height) = Widgets.sizeDp(context, manager, id, 320 to 230)
            manager.updateAppWidget(id, build(context, height))
        }

        /** Cuántos avisos caben y si queda sitio para «Avisar de algo» al pie. */
        fun layoutFor(heightDp: Int): Pair<Int, Boolean> {
            var free = heightDp - HEADER_DP
            val report = free >= REPORT_DP + ROW_DP
            if (report) free -= REPORT_DP
            return (free / ROW_DP).coerceIn(1, ROW_IDS.size) to report
        }

        /** Los avisos activos a menos de [NEARBY_METERS], del más nuevo al más viejo, con su distancia. */
        private fun nearbyAlerts(context: Context, now: Long): List<Pair<RoadAlert, Double>> {
            val here = LastPosition.get(context) ?: return emptyList()
            return AlertRules.active(AlertRepository.alerts.value, now)
                .map { it to NearbyRoutes.distanceMeters(here.first, here.second, it.latitude, it.longitude) }
                .filter { (_, distance) -> distance <= NEARBY_METERS }
        }

        /** El tablero con los avisos que quepan en [heightDp]. */
        fun build(context: Context, heightDp: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_alerts)
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_ALERTS, Widgets.REQUEST_ALERTS)
            )
            views.setImageViewBitmap(R.id.widgetAlertsMark, WidgetArt.mark(context))

            val here = LastPosition.get(context)
            val now = System.currentTimeMillis()
            val all = nearbyAlerts(context, now)
            val (rows, report) = layoutFor(heightDp)
            val shown = all.take(rows)
            views.setTextViewText(
                R.id.widgetAlertsCount,
                if (all.isEmpty()) {
                    context.getString(R.string.widget_alerts_radius)
                } else {
                    context.resources.getQuantityString(R.plurals.widget_alerts_count, all.size, all.size)
                }
            )

            ROW_IDS.forEachIndexed { index, rowId ->
                val item = shown.getOrNull(index)
                views.setViewVisibility(rowId, if (item == null) View.GONE else View.VISIBLE)
                if (item != null) fillRow(context, views, index, item.first, item.second, now)
            }
            views.setViewVisibility(R.id.widgetAlertsReport, if (report) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.widgetAlertsReportText, context.getString(R.string.widget_alerts_report))
            views.setImageViewBitmap(
                R.id.widgetAlertsReportIcon,
                Widgets.icon(context, R.drawable.alertas_ic_plus, ContextCompat.getColor(context, R.color.widget_pill_accent), sizeDp = 18)
            )

            // Sin avisos, el «todo tranquilo» ocupa el sitio libre, centrado.
            views.setViewVisibility(R.id.widgetAlertsEmpty, if (shown.isEmpty()) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widgetAlertsSpacer, if (shown.isEmpty()) View.GONE else View.VISIBLE)
            if (shown.isEmpty()) {
                val located = here != null
                views.setImageViewBitmap(
                    R.id.widgetAlertsEmptyIcon,
                    if (located) {
                        WidgetArt.iconDisk(context, R.drawable.alertas_ic_check, ContextCompat.getColor(context, R.color.petrol), 44)
                    } else {
                        WidgetArt.iconDisk(context, R.drawable.alertas_ic_pin, ContextCompat.getColor(context, R.color.stone_500), 44)
                    }
                )
                views.setTextViewText(
                    R.id.widgetAlertsEmptyTitle,
                    context.getString(if (located) R.string.widget_alerts_empty else R.string.widget_alerts_no_location_title)
                )
                views.setTextViewText(
                    R.id.widgetAlertsEmptyText,
                    context.getString(if (located) R.string.widget_alerts_empty_text else R.string.widget_alerts_no_location)
                )
            }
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
                WidgetArt.iconDisk(context, AlertStyle.icon(alert.type), ContextCompat.getColor(context, AlertStyle.color(alert.type)))
            )
            // «Micro lleno · Línea B»: el micro del que habla, si lo dijo quien avisó.
            val route = alert.routeId?.let { RouteRepository.byId(it)?.name }
            val type = context.getString(AlertStyle.label(alert.type))
            views.setTextViewText(TITLE_IDS[index], listOfNotNull(type, route).joinToString(" · "))
            views.setTextViewText(
                TEXT_IDS[index],
                listOfNotNull(
                    alert.placeName?.takeIf { it.isNotBlank() },
                    context.getString(R.string.widget_alert_distance, context.formatDistance(distanceMeters))
                ).joinToString(" · ")
            )
            // Hace cuánto, como un reloj del tablero: «6 min», «2 h».
            val minutes = ((now - alert.createdAt) / 60_000L).coerceAtLeast(0)
            val hours = minutes >= 60
            views.setTextViewText(AGO_IDS[index], (if (hours) minutes / 60 else minutes).toString())
            views.setTextViewText(
                UNIT_IDS[index],
                context.getString(if (hours) R.string.widget_alert_hours_ago else R.string.widget_alert_minutes_ago)
            )
        }
    }
}
