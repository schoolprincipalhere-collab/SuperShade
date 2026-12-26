package com.supershade.ui.shortcut

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.supershade.service.ShadeService
import com.supershade.service.SuperShadeAccessibilityService
import com.supershade.service.SuperShadeTileService
import com.supershade.settings.ShadeSettings
import com.supershade.shizuku.StatusBarGovernor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * One tap switches SuperShade fully off, including its Accessibility permission, before paying.
 * The next tap switches it on again. It has its own app icon, because the panel is gone meanwhile.
 */
class BankModeActivity : Activity() {

    private companion object {
        var busy = false
    }

    private val settings: ShadeSettings by inject()
    private val governor: StatusBarGovernor by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (busy || savedInstanceState != null) {
            finish()
            return
        }
        busy = true
        scope.launch {
            try {
                if (settings.isActive.first()) switchOff() else switchOn()
            } catch (_: Exception) {
                say("Could not switch. Please check Accessibility in Settings.")
            } finally {
                busy = false
                finish()
            }
        }
    }

    private suspend fun switchOff() {
        settings.setActive(false)
        // Brings the phone's own panel back while Shizuku can still be reached.
        governor.enableExpansion()
        SuperShadeAccessibilityService.instance?.disableSelf()
        stopService(Intent(this, ShadeService::class.java))
        SuperShadeTileService.requestUpdate(this)
        delay(500L)
        if (isAccessibilityOn()) {
            say("Please turn SuperShade off here before paying")
            openAccessibilitySettings()
        } else {
            say("Bank mode on. Accessibility is off.")
        }
    }

    private suspend fun switchOn() {
        settings.setActive(true)
        startForegroundService(Intent(this, ShadeService::class.java))
        SuperShadeTileService.requestUpdate(this)
        if (!isAccessibilityOn() && governor.canRunPrivileged) {
            val others = enabledServices().filter { it.isNotBlank() }
            val all = (others + service().flattenToString()).joinToString(":")
            governor.putSetting("secure", "enabled_accessibility_services", all)
            governor.putSetting("secure", "accessibility_enabled", "1")
            delay(800L)
        }
        if (isAccessibilityOn()) {
            say("SuperShade is on again")
        } else {
            say("Turn SuperShade on here to use the panel again")
            openAccessibilitySettings()
        }
    }

    private fun service() = ComponentName(this, SuperShadeAccessibilityService::class.java)

    private fun enabledServices(): List<String> =
        Settings.Secure.getString(contentResolver, "enabled_accessibility_services").orEmpty().split(":")

    private fun isAccessibilityOn(): Boolean =
        enabledServices().any { ComponentName.unflattenFromString(it) == service() }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {}
    }

    private fun say(text: String) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }
}
