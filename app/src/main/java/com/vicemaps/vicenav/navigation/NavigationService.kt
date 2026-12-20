package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.i18n.L10n
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vicemaps.vicenav.MainActivity
import com.vicemaps.vicenav.R
import com.vicemaps.vicenav.ui.components.formatDistance
import com.vicemaps.vicenav.ui.components.formatTravelTime
import com.vicemaps.vicenav.widget.NavigationWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps turn-by-turn guidance alive while the app is in the background
 * or the screen is off. It mirrors the current maneuver and ETA in an ongoing notification
 * (visible on the lock screen) and refreshes the home-screen widget.
 */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            NavigationStatusBus.active.value = null
            NavigationStatusBus.stopRequests.tryEmit(Unit)
            NavigationWidgetProvider.updateAll(this, null)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // Android 14+ forbids starting a location-typed foreground service without location permission.
        if (!hasLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, buildNotification(NavigationStatusBus.active.value))
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (collectJob == null) {
            collectJob = scope.launch {
                NavigationStatusBus.active.collectLatest { state ->
                    if (state == null) {
                        NavigationWidgetProvider.updateAll(this@NavigationService, null)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        notifyState(buildNotification(state))
                        NavigationWidgetProvider.updateAll(this@NavigationService, state)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    private fun notifyState(notification: Notification) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            L10n.t("Navigazione attiva"),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = L10n.t("Manovra, distanza e tempo di arrivo durante la navigazione")
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: ActiveNavigation?): Notification {
        val title = if (state != null) L10n.f("Naviga verso {0}", state.destinationTitle) else L10n.t("Navigazione attiva")
        val text = if (state != null) {
            "${state.instruction} • ${state.distanceText}"
        } else {
            L10n.t("Navigazione in corso")
        }
        val expanded = if (state != null) {
            "${state.instruction} (${state.distanceText})\n" +
                "${formatTravelTime(state.remainingDurationSeconds)} • " +
                L10n.f("{0} rimanenti", formatDistance(state.remainingDistanceMeters))
        } else {
            text
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NavigationService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .addAction(0, L10n.t("Esci"), stopIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "vicenav_navigation"
        const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.vicemaps.vicenav.ACTION_STOP_NAVIGATION"

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            if (!hasLocationPermission(context)) return
            val intent = Intent(context, NavigationService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}
