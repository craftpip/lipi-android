package pe.boniface.lipi.core.session

import pe.boniface.lipi.core.audio.Voice
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * How the voice looks move, for the bubble (BubbleView) and the tiles in Settings alike. Sizes are parts of the disc's
 * radius. Nothing here moves by a clock alone but the slow drift of the wave and the blob: the shapes are the voice's.
 */
class VoiceMotion {
    var level = 0f; private set
    var low = 0f; private set
    var open = 0f; private set
    var bright = 0f; private set
    var hiss = 0f; private set
    private var travel = 0f // how far the wave and the blob's edge have drifted, in radians

    /** Whether anything still shows: a look at rest needs no more frames. */
    val moving: Boolean get() = level > 0f || low > 0f || open > 0f || bright > 0f || hiss > 0f

    /**
     * Moves toward [voice] over [dtMs]: up within a frame or two, down softly, so it is smooth and never behind.
     * At once when [still] (the phone's animations are off).
     */
    fun follow(voice: Voice, dtMs: Float, still: Boolean = false) {
        val up = if (still) 1f else 1f - exp(-dtMs / UP_MS)
        val down = if (still) 1f else 1f - exp(-dtMs / DOWN_MS)
        level = eased(level, voice.level, up, down)
        low = eased(low, voice.low, up, down)
        open = eased(open, voice.open, up, down)
        bright = eased(bright, voice.bright, up, down)
        hiss = eased(hiss, voice.hiss, up, down)
        if (!still) travel = (travel + dtMs * (0.0016f + 0.006f * level)) % (200 * PI.toFloat())
    }

    private fun eased(from: Float, to: Float, up: Float, down: Float): Float {
        val next = from + (to - from) * if (to > from) up else down
        return if (to == 0f && next < 0.01f) 0f else next
    }

    /** Bar [i], left to right: the hum, the open vowels, the bright ones, the s. */
    fun bar(i: Int): Float = when (i) {
        0 -> low
        1 -> open
        2 -> bright
        else -> hiss
    }

    /** The wave's height at [x] (-1 to 1): hums roll in long waves, vowels in shorter ones, an s is a fine ripple. */
    fun wave(x: Float): Float {
        val a = x * PI.toFloat()
        val sum = 0.42f * low * sin(1.5f * a + travel) + 0.36f * open * sin(2.4f * a - 1.2f * travel) +
            0.24f * bright * sin(3.7f * a + 1.7f * travel) + 0.10f * hiss * sin(6.5f * a - 2.4f * travel)
        return sum * (1f - x * x) // still at the ends, full in the middle
    }

    /** The blob's edge at [angle], [layer] 0 the core: loudness swells it, each kind of sound bends it its own way. */
    fun blob(angle: Float, layer: Int): Float {
        val t = travel * 0.6f + layer * 1.1f
        val size = 0.27f + 0.24f * level
        val edge = 0.012f * sin(2 * angle + t) + 0.08f * low * sin(2 * angle - t) + 0.06f * open * sin(3 * angle + t) +
            0.035f * bright * sin(4 * angle - 1.4f * t) + 0.022f * hiss * sin(7 * angle + 2f * t)
        return ((size + edge) * (1f + 0.22f * layer)).coerceIn(0.05f, 0.96f)
    }

    /** The pulse's three rings: the hum in the middle, the vowels round it, the s at the rim. */
    fun pulse(ring: Int): Float = when (ring) {
        0 -> low
        1 -> maxOf(open, bright)
        else -> hiss
    }

    companion object {
        const val BARS = 4

        /** How solid the blob's [layer] is: a full core, two clearer ones round it. */
        fun shade(layer: Int): Float = when (layer) {
            0 -> 1f
            1 -> 0.5f
            else -> 0.26f
        }

        private const val UP_MS = 18f
        private const val DOWN_MS = 90f
    }
}
