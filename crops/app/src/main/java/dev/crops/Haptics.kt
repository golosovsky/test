package dev.crops

import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * What a finger should feel: a ridge going by, a detent or an edge catching, the end of the road, something picked up; the
 * shutter pressed, a photo, a clip beginning, locked and cut; something thrown away; the next choice in a menu, a file saved, and one that failed.
 */
enum class Feel { RIDGE, DETENT, STOP, GRAB, PRESS, PHOTO, BEGIN, LOCK, CUT, GONE, CHOICE, SAVED, FAILED }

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
        else {
            // Primitive, strength, ms after the one before.
            fun feel(vararg p: Triple<Int, Float, Int>) = VibrationEffect.startComposition().apply { p.forEach { (what, scale, delay) -> addPrimitive(what, scale, delay) } }.compose()
            val tick = Composition.PRIMITIVE_TICK; val click = Composition.PRIMITIVE_CLICK; val thud = Composition.PRIMITIVE_THUD
            mapOf(
                Feel.RIDGE to feel(Triple(tick, 0.7f, 0)),
                Feel.DETENT to feel(Triple(click, 1f, 0)),
                Feel.STOP to feel(Triple(thud, 1f, 0)),
                Feel.GRAB to feel(Triple(tick, 0.8f, 0), Triple(click, 1f, 30)),
                Feel.PRESS to feel(Triple(tick, 1f, 0)),
                Feel.PHOTO to feel(Triple(click, 0.8f, 0), Triple(tick, 1f, 40)),
                Feel.BEGIN to feel(Triple(click, 1f, 0)),
                Feel.LOCK to feel(Triple(tick, 0.7f, 0), Triple(click, 0.9f, 25)),
                Feel.CUT to feel(Triple(click, 0.9f, 0), Triple(thud, 1f, 20)),
                Feel.GONE to feel(Triple(thud, 0.8f, 0), Triple(tick, 0.6f, 30)),
                Feel.CHOICE to feel(Triple(tick, 1f, 0)),
                Feel.SAVED to feel(Triple(click, 0.9f, 0), Triple(click, 0.9f, 90)),
                Feel.FAILED to feel(Triple(thud, 1f, 0), Triple(thud, 0.7f, 110)),
            )
        }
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
            Feel.RIDGE, Feel.CHOICE -> if (new) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
            Feel.DETENT -> HapticFeedbackConstants.CONTEXT_CLICK
            Feel.STOP -> if (new) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.LONG_PRESS
            Feel.GRAB, Feel.BEGIN, Feel.LOCK -> HapticFeedbackConstants.LONG_PRESS
            Feel.PRESS -> HapticFeedbackConstants.VIRTUAL_KEY
            Feel.PHOTO, Feel.CUT, Feel.SAVED -> HapticFeedbackConstants.CONFIRM
            Feel.GONE, Feel.FAILED -> HapticFeedbackConstants.REJECT
        })
    }
}
