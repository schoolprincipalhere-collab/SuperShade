package com.supershade.ui.shortcut

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.supershade.overlay.OpenFrom
import com.supershade.overlay.OpenFromPrefs
import com.supershade.service.ShadeService
import com.supershade.settings.ShadeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * App icon "Quick panel", for launchers that can only list apps. It opens the panel only while
 * "Open panel from" is set to "App icon".
 */
class QuickPanelActivity : Activity() {

    private val settings: ShadeSettings by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            leave()
            return
        }
        if (OpenFromPrefs.current(this) != OpenFrom.APP) {
            say("To use this, set Open panel from to App icon in SuperShade.")
            leave()
            return
        }
        scope.launch {
            try {
                if (settings.isActive.first()) {
                    startForegroundService(
                        Intent(this@QuickPanelActivity, ShadeService::class.java)
                            .setAction(ShadeService.ACTION_OPEN_SHADE)
                            .putExtra(ShadeService.EXTRA_EXPAND_QS, true)
                    )
                } else {
                    say("SuperShade is off. Turn it on first.")
                }
            } catch (_: Exception) {
                say("Could not open the panel.")
            } finally {
                leave()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun leave() {
        finish()
        overridePendingTransition(0, 0)
    }

    private fun say(text: String) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }
}
