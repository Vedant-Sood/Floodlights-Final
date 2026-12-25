package org.floodlight.replay.tools

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Short vibration patterns: three long for stop, two short for a warning, one long for limited sensing, one tick for a hit. */
class Buzz(context: Context) {
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val motor: Vibrator? = if (Build.VERSION.SDK_INT >= 31)
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    var on: Boolean
        get() = settings.getBoolean("vibrate", true)
        set(value) = settings.edit().putBoolean("vibrate", value).apply()

    fun stop() = play(0, 350, 120, 350, 120, 350)
    fun warn() = play(0, 120, 100, 120)
    fun limited() = play(0, 700)
    /** [always] is for confirming a press, even with alert vibration off. */
    fun tick(always: Boolean = false) = play(0, 60, always = always)
    private fun play(vararg pattern: Long, always: Boolean = false) {
        if (!on && !always) return
        try {
            if (Build.VERSION.SDK_INT >= 26) motor?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            else @Suppress("DEPRECATION") motor?.vibrate(pattern, -1)
        } catch (_: RuntimeException) { }
    }
}
