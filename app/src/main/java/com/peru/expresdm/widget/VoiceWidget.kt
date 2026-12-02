package com.peru.expresdm.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.peru.expresdm.R

/** «Hablar con Subo»: un botón de 1×1 que abre la app con el asistente escuchando. */
class VoiceWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
    }

    companion object {
        fun render(context: Context, manager: AppWidgetManager, id: Int) = manager.updateAppWidget(id, build(context))

        fun build(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_voice)
            views.setImageViewBitmap(
                R.id.widgetVoiceIcon,
                Widgets.icon(
                    context,
                    R.drawable.ic_mic,
                    ContextCompat.getColor(context, R.color.on_brand),
                    ContextCompat.getColor(context, R.color.brand),
                    sizeDp = 46
                )
            )
            views.setOnClickPendingIntent(
                R.id.widgetRoot, Widgets.open(context, Widgets.ACTION_VOICE, Widgets.REQUEST_VOICE)
            )
            return views
        }
    }
}
