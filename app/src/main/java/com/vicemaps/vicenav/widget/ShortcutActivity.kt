package com.vicemaps.vicenav.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.vicemaps.vicenav.MainActivity

/**
 * Invisible step between a launcher shortcut and MainActivity. The system always starts static
 * shortcuts clearing their task: pointing them at MainActivity would close it and end the active
 * guidance, while from here the running activity just receives the action.
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                action = intent?.action?.takeIf { it in LaunchActions.ALL }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
        )
        finish()
    }
}
