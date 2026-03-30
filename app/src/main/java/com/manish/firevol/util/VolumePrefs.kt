package com.manish.firevol.util

import android.content.Context
import androidx.core.content.edit
import kotlin.math.roundToInt

class VolumePrefs(context: Context) {

    companion object {
        const val MIN_STEPS = 5
        const val MAX_STEPS = 50
        const val DEFAULT_STEPS = 30
    }

    private val prefs = context.getSharedPreferences("firevol_prefs", Context.MODE_PRIVATE)

    var maxSteps: Int
        get() = prefs.getInt("max_steps", DEFAULT_STEPS).coerceIn(MIN_STEPS, MAX_STEPS)
        set(value) = prefs.edit { putInt("max_steps", value.coerceIn(MIN_STEPS, MAX_STEPS)) }

    var currentStep: Int
        get() = prefs.getInt("current_step", DEFAULT_STEPS / 2).coerceIn(0, maxSteps)
        set(value) = prefs.edit { putInt("current_step", value.coerceIn(0, maxSteps)) }

    var serviceEnabled: Boolean
        get() = prefs.getBoolean("service_enabled", false)
        set(value) = prefs.edit { putBoolean("service_enabled", value) }

    /** Maps a user-facing step to the device's internal music-stream range. */
    fun toInternalVolume(step: Int = currentStep, max: Int = maxSteps, internalMax: Int = 15): Int {
        if (max <= 0) return 0
        return (step * internalMax.toDouble() / max).roundToInt().coerceIn(0, internalMax)
    }

    fun stepFromInternalVolume(internalVolume: Int, max: Int = maxSteps, internalMax: Int = 15): Int {
        if (max <= 0 || internalMax <= 0) return 0
        return (internalVolume * max.toDouble() / internalMax).roundToInt().coerceIn(0, max)
    }
}
