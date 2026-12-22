package com.vicemaps.vicenav

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.vicemaps.vicenav.config.SavedPlaceKind
import com.vicemaps.vicenav.links.ExternalDestinationParser
import com.vicemaps.vicenav.ui.drive.DriveRoute
import com.vicemaps.vicenav.ui.drive.DriveViewModel
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    private val viewModel: DriveViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(applicationContext)
        // Tiles come from the loopback proxy (disk cache first), so MapLibre must keep trying
        // requests even when the device has no network.
        MapLibre.setConnected(true)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            DriveRoute(viewModel)
        }
        // A recreated activity, or one reopened from the recent apps, still carries the old intent.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    /** Map links, shared texts and launcher shortcuts. */
    private fun open(intent: Intent) {
        val target = when (intent.action) {
            ACTION_SEARCH -> return viewModel.openSearchShortcut()
            ACTION_HOME -> return viewModel.openSavedPlaceShortcut(SavedPlaceKind.HOME)
            ACTION_WORK -> return viewModel.openSavedPlaceShortcut(SavedPlaceKind.WORK)
            Intent.ACTION_VIEW -> intent.dataString?.let(ExternalDestinationParser::parseUri)
            Intent.ACTION_SEND ->
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(ExternalDestinationParser::parseSharedText)
            else -> return
        }
        if (target != null) viewModel.openExternal(target) else viewModel.onUnreadableExternal()
    }

    private companion object {
        const val ACTION_SEARCH = "com.vicemaps.vicenav.action.SEARCH"
        const val ACTION_HOME = "com.vicemaps.vicenav.action.HOME"
        const val ACTION_WORK = "com.vicemaps.vicenav.action.WORK"
    }
}
