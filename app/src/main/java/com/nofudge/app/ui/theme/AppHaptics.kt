package com.nofudge.app.ui.theme

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.staticCompositionLocalOf
import com.nofudge.app.data.HapticIntensity
import com.nofudge.app.data.HapticSettings

class AppHaptics(
    context: Context?,
    private val settings: HapticSettings = HapticSettings()
) {
    private val vibrator: Vibrator? = context?.let { ctx ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun tick(overrideIntensity: HapticIntensity? = null) {
        if (overrideIntensity == null && !settings.enabled) return
        val lvl = overrideIntensity ?: settings.intensity
        pulse(lvl.tickMs, lvl.tickAmp)
    }

    fun confirm(overrideIntensity: HapticIntensity? = null) {
        if (overrideIntensity == null && !settings.enabled) return
        val lvl = overrideIntensity ?: settings.intensity
        pulse(lvl.confirmMs, lvl.confirmAmp)
    }

    fun warn(overrideIntensity: HapticIntensity? = null) {
        if (overrideIntensity == null && !settings.enabled) return
        val lvl = overrideIntensity ?: settings.intensity
        pulse(lvl.heavyMs, lvl.heavyAmp)
    }

    private fun pulse(durationMs: Long, amplitude: Int) {
        runCatching {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            val amp = if (v.hasAmplitudeControl()) amplitude.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
            v.vibrate(VibrationEffect.createOneShot(durationMs, amp))
        }
    }
}

val LocalAppHaptics = staticCompositionLocalOf { AppHaptics(null, HapticSettings(enabled = false)) }
