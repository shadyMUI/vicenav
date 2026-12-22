package com.vicemaps.vicenav.widget

import com.vicemaps.vicenav.i18n.L10n
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.vicemaps.vicenav.MainActivity
import com.vicemaps.vicenav.R
import com.vicemaps.vicenav.config.SettingsRepository
import com.vicemaps.vicenav.navigation.ActiveNavigation
import com.vicemaps.vicenav.navigation.NavigationStatusBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home-screen widget showing the current maneuver and arrival or, when no navigation is active,
 * the search, Home and Work buttons.
 */
class NavigationWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // After a reboot the process starts here, before the app has applied the saved language.
        val app = context.applicationContext
        val pending: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                runCatching {
                    withTimeoutOrNull(SETTINGS_TIMEOUT_MILLIS) { SettingsRepository(app).settings.first() }
                        ?.let { L10n.apply(it.language) }
                }
                val views = buildViews(app, NavigationStatusBus.active.value)
                appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private const val SETTINGS_TIMEOUT_MILLIS = 5_000L

        // One request code per button; 0 opens the app.
        private const val REQUEST_OPEN = 0
        private const val REQUEST_SEARCH = 10
        private const val REQUEST_HOME = 11
        private const val REQUEST_WORK = 12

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
            views.setOnClickPendingIntent(R.id.widget_root, launchIntent(context, REQUEST_OPEN, action = null))
            val guidanceVisibility = if (state == null) View.GONE else View.VISIBLE
            views.setViewVisibility(R.id.widget_instruction, guidanceVisibility)
            views.setViewVisibility(R.id.widget_eta, guidanceVisibility)
            views.setViewVisibility(R.id.widget_actions, if (state == null) View.VISIBLE else View.GONE)
            if (state == null) {
                views.setTextViewText(R.id.widget_title, "ViceNav • " + L10n.t("Nessuna navigazione attiva"))
                bindButton(context, views, R.id.widget_search, L10n.t("Cerca"), REQUEST_SEARCH, LaunchActions.SEARCH)
                bindButton(context, views, R.id.widget_home, L10n.t("Casa"), REQUEST_HOME, LaunchActions.HOME)
                bindButton(context, views, R.id.widget_work, L10n.t("Lavoro"), REQUEST_WORK, LaunchActions.WORK)
            } else {
                views.setTextViewText(R.id.widget_title, "→ ${state.destinationTitle}")
                views.setTextViewText(R.id.widget_instruction, state.maneuverLine())
                views.setTextViewText(R.id.widget_eta, state.arrivalLine())
            }
            return views
        }

        private fun bindButton(
            context: Context,
            views: RemoteViews,
            viewId: Int,
            label: String,
            requestCode: Int,
            action: String,
        ) {
            views.setTextViewText(viewId, label.uppercase(L10n.locale))
            views.setOnClickPendingIntent(viewId, launchIntent(context, requestCode, action))
        }

        private fun launchIntent(context: Context, requestCode: Int, action: String?): PendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                Intent(context, MainActivity::class.java).apply {
                    this.action = action
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
