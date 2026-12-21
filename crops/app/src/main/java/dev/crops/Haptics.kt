package dev.crops

import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/** What a finger should feel: a ridge going by, a detent or an edge catching, the end of the road, something picked up. */
enum class Feel { RIDGE, DETENT, STOP, GRAB }

/**
 * Android's vibrator composition primitives where the phone has them (Galaxy phones do), else the system's haptic
 * constants; both follow the phone's touch-feedback setting.
 */
class Haptics(private val view: View) {
    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= 31) view.context.getSystemService(VibratorManager::class.java)?.defaultVibrator else null
    }
    /** Built once, so turning allocates nothing; null where the phone lacks these primitives. */
    private val effects: Map<Feel, VibrationEffect>? by lazy {
        val v = vibrator
        if (Build.VERSION.SDK_INT < 33 || v == null || !v.hasVibrator() || !v.areAllPrimitivesSupported(Composition.PRIMITIVE_TICK,
                Composition.PRIMITIVE_CLICK, Composition.PRIMITIVE_THUD)) null
        else mapOf(
            Feel.RIDGE to VibrationEffect.startComposition().addPrimitive(Composition.PRIMITIVE_TICK, 0.7f).compose(),
            Feel.DETENT to VibrationEffect.startComposition().addPrimitive(Composition.PRIMITIVE_CLICK, 1f).compose(),
            Feel.STOP to VibrationEffect.startComposition().addPrimitive(Composition.PRIMITIVE_THUD, 1f).compose(),
            Feel.GRAB to VibrationEffect.startComposition().addPrimitive(Composition.PRIMITIVE_TICK, 0.8f).addPrimitive(Composition.PRIMITIVE_CLICK, 1f, 30).compose(),
        )
    }
    private val touch by lazy { if (Build.VERSION.SDK_INT >= 33) VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) else null }

    /** The last haptic and how many of each, for tests (Robolectric has no motor). */
    internal var last: String? = null
        private set
    internal val felt = HashMap<String, Int>()

    fun play(f: Feel) {
        last = f.name; felt[f.name] = (felt[f.name] ?: 0) + 1
        val e = effects?.get(f)
        if (e != null && Build.VERSION.SDK_INT >= 33) { vibrator!!.vibrate(e, touch!!); return }
        val new = Build.VERSION.SDK_INT >= 34
        view.performHapticFeedback(when (f) {
            Feel.RIDGE -> if (new) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
            Feel.DETENT -> HapticFeedbackConstants.CONTEXT_CLICK
            Feel.STOP -> if (new) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.LONG_PRESS
            Feel.GRAB -> HapticFeedbackConstants.LONG_PRESS
        })
    }
}
