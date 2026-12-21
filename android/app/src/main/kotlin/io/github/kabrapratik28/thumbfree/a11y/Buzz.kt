package io.github.kabrapratik28.thumbfree.a11y

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager
import io.github.kabrapratik28.thumbfree.app.AppGraph

/**
 * A short buzz for the bubble and its buttons, through the vibrator itself: a view's haptic feedback does nothing while
 * the phone's own touch feedback is off, which many owners turn off for the keyboard. Settings > Bubble turns it off.
 */
object Buzz {
    /** A light tick, for a button. */
    fun tick(context: Context) = play(context, VibrationEffect.EFFECT_TICK)

    /** A firmer click, for a switch of state: active or not, another device. */
    fun click(context: Context) = play(context, VibrationEffect.EFFECT_CLICK)

    private fun play(context: Context, effect: Int) {
        if (AppGraph.initialized && !AppGraph.settings.buttonVibration) return
        runCatching {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(VibrationEffect.createPredefined(effect))
        }
    }
}
