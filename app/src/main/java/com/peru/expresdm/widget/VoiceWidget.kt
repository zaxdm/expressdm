package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.peru.expresdm.R

/** «Hablar con Subo»: un botón de 1×1 que abre la app con el asistente escuchando. */
class VoiceWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
    }

    companion object {
        private const val MIC_DP = 46

        fun render(context: Context, manager: AppWidgetManager, id: Int) = manager.updateAppWidget(id, build(context))

        fun build(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_voice)
            views.setImageViewBitmap(R.id.widgetVoiceIcon, Widgets.icon(
                    context, R.drawable.ic_mic, context.getColor(R.color.stone_900), context.getColor(R.color.brand),
                    sizeDp = MIC_DP, insetRatio = 0.27f
                ))
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_VOICE, Widgets.REQUEST_VOICE)
            )
            return views
        }
    }
}
