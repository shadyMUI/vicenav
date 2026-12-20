package com.vicemaps.vicenav.widget

import com.vicemaps.vicenav.i18n.L10n
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.vicemaps.vicenav.MainActivity
import com.vicemaps.vicenav.R
import com.vicemaps.vicenav.navigation.ActiveNavigation
import com.vicemaps.vicenav.navigation.NavigationStatusBus
import com.vicemaps.vicenav.ui.components.formatDistance
import com.vicemaps.vicenav.ui.components.formatTravelTime

/** Home-screen widget showing the current maneuver and ETA (or an idle label). */
class NavigationWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context, NavigationStatusBus.active.value)
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
    }

    companion object {
        fun updateAll(context: Context, state: ActiveNavigation?) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(
                ComponentName(context, NavigationWidgetProvider::class.java),
            )
            if (ids.isEmpty()) return
            val views = buildViews(context, state)
            ids.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun buildViews(context: Context, state: ActiveNavigation?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_navigation)
            val launch = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, launch)
            if (state == null) {
                views.setTextViewText(R.id.widget_title, "ViceNav")
                views.setTextViewText(R.id.widget_instruction, L10n.t("Nessuna navigazione attiva"))
                views.setTextViewText(R.id.widget_eta, "")
            } else {
                views.setTextViewText(R.id.widget_title, "→ ${state.destinationTitle}")
                views.setTextViewText(
                    R.id.widget_instruction,
                    "${state.instruction} • ${state.distanceText}",
                )
                views.setTextViewText(
                    R.id.widget_eta,
                    "${formatTravelTime(state.remainingDurationSeconds)} • " +
                        "${formatDistance(state.remainingDistanceMeters)}",
                )
            }
            return views
        }
    }
}
