package dev.peatsfast

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.roundToInt

enum class Feel {
    TAP, ON, OFF, STEP, CENTRE, EDGE, ANC, TRANSPARENCY, ANC_OFF
}

enum class Strength(val scale: Float) { OFF(0f), LIGHT(0.4f), STRONG(1f) }

/**
 * Vibration, driven directly rather than through the system's touch feedback. That feedback is faint on
 * Samsung phones and goes away with their "touch interactions" setting, so an app cannot make it strong.
 * Each feel is a waveform with its own amplitudes, up to the motor's full 255. It works the same
 * whichever of Android's optional ready-made effects a phone has.
 */
class Haptics(context: Context) {
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    private val prefs = context.getSharedPreferences("haptics", Context.MODE_PRIVATE)
    private var last = 0L

    var strength = Strength.entries.getOrElse(prefs.getInt("strength", Strength.STRONG.ordinal)) { Strength.STRONG }
        set(value) { field = value; prefs.edit().putInt("strength", value.ordinal).apply() }

    fun play(feel: Feel) {
        if (strength == Strength.OFF || !vibrator.hasVibrator()) return
        val now = SystemClock.uptimeMillis()
        // Steps of a fast drag would melt into one buzz.
        if (feel == Feel.STEP && now - last < 45) return
        last = now
        val effect = effect(feel, strength.scale)
        // Counted as media, so that the strength chosen in the app is what is felt.
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        else @Suppress("DEPRECATION") vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
    }

    fun describe() = "vibrator ${vibrator.hasVibrator()}, amplitude control ${vibrator.hasAmplitudeControl()}, strength $strength"

    companion object {
        /** Pulse length and amplitude, then the pause before the next pulse. */
        private class Pulse(val ms: Long, val amplitude: Int, val pause: Long = 0)

        private fun pulses(feel: Feel) = when (feel) {
            Feel.TAP -> listOf(Pulse(24, 255))
            Feel.ON -> listOf(Pulse(12, 150, 45), Pulse(28, 255))
            Feel.OFF -> listOf(Pulse(26, 255, 45), Pulse(12, 130))
            Feel.STEP -> listOf(Pulse(12, 190))
            Feel.CENTRE -> listOf(Pulse(26, 255))
            Feel.EDGE -> listOf(Pulse(38, 255))
            // Each mode can be told apart without looking: closing in, opening up, and one plain knock.
            Feel.ANC -> listOf(Pulse(14, 110, 35), Pulse(18, 180, 35), Pulse(40, 255))
            Feel.TRANSPARENCY -> listOf(Pulse(40, 255, 35), Pulse(18, 180, 35), Pulse(14, 110))
            Feel.ANC_OFF -> listOf(Pulse(45, 255))
        }

        fun effect(feel: Feel, scale: Float): VibrationEffect {
            val timings = ArrayList<Long>(); val amplitudes = ArrayList<Int>()
            for (p in pulses(feel)) {
                timings += p.ms; amplitudes += (p.amplitude * scale).roundToInt().coerceIn(1, 255)
                if (p.pause > 0) { timings += p.pause; amplitudes += 0 }
            }
            return VibrationEffect.createWaveform(timings.toLongArray(), amplitudes.toIntArray(), -1)
        }
    }
}
