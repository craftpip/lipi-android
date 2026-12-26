package pe.boniface.lipi.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the bubble shows of the voice right now, each 0 to 1: how loud it is ([level]), and how much there is of each
 * kind of sound. [low] is the hum of the voice (m, oo), [open] the open vowels (aa, o), [bright] the bright ones (ee, e)
 * and [hiss] the breath of s, sh, t.
 */
data class Voice(val level: Float, val low: Float, val open: Float, val bright: Float, val hiss: Float) {
    companion object {
        val SILENT = Voice(0f, 0f, 0f, 0f, 0f)

        /** A voice known only by how loud it is. */
        fun even(level: Float) = Voice(level, level, level, level, level)
    }
}

/**
 * Measures the [Voice] of a take, every 20 ms, with nothing held back or averaged: the bubble does its own
 * smoothing as it draws. Each kind of sound is judged against its own quiet and its own loudest of the last seconds, so
 * a soft voice moves the bubble as much as a loud one, and a quiet room or a steady hum leaves it at rest.
 */
class VoiceMeter {
    private val all = Band(100f, 7_000f)
    private val low = Band(100f, 350f)
    private val open = Band(350f, 900f)
    private val bright = Band(900f, 2_400f)
    private val hiss = Band(2_400f, 7_000f)

    private var filled = 0

    /**
     * Hears the first [count] of [samples] (16 kHz PCM16), which follow the ones heard before, and gives [onVoice] the
     * voice of each 20 ms they complete.
     */
    fun hear(samples: ShortArray, count: Int, onVoice: (Voice) -> Unit) {
        for (i in 0 until count) {
            val x = samples[i] / 32768f
            all.add(x)
            low.add(x)
            open.add(x)
            bright.add(x)
            hiss.add(x)
            if (++filled == STEP_SAMPLES) {
                filled = 0
                onVoice(judge())
            }
        }
    }

    private fun judge(): Voice {
        val level = all.judge(Float.NEGATIVE_INFINITY)
        // Far under the whole voice, a kind of sound is only what leaks in from the others.
        val under = all.nowDbfs - LEAK_DB
        val l = low.judge(under)
        val o = open.judge(under)
        val b = bright.judge(under)
        val h = hiss.judge(under)
        // The strongest kind stands out over the rest, so one sound looks unlike the next.
        val most = maxOf(maxOf(l, o), maxOf(b, h))
        return Voice(level, apart(l, most), apart(o, most), apart(b, most), apart(h, most))
    }

    private fun apart(part: Float, most: Float) =
        if (most == 0f) 0f else part * (0.35f + 0.65f * (part / most) * (part / most))

    /** The sound between two pitches: a second-order high-pass, then a low-pass. */
    private class Band(fromHz: Float, toHz: Float) {
        private val highPass = Filter(fromHz, high = true)
        private val lowPass = Filter(toHz, high = false)
        private var steady = 0f // the power, eased over ~100 ms: its dips are the room, not chance
        private val dips = FloatArray(QUIET_SECONDS) { Float.MAX_VALUE } // the quietest of each of the last seconds
        private var second = 0
        private var heardMs = 0f
        private var peak = MIN_PEAK_DBFS

        var nowDbfs = 0f; private set

        private var sum = 0f

        fun add(x: Float) {
            val y = lowPass.next(highPass.next(x))
            sum += y * y
        }

        /** How strong the last 20 ms were, 0 to 1; 0 up to [under] dBFS. */
        fun judge(under: Float): Float {
            val ms = STEP_SAMPLES / 16f
            val power = sum / STEP_SAMPLES
            sum = 0f
            steady = if (heardMs == 0f && second == 0) power else steady + (power - steady) * minOf(1f, ms / 100f)
            heardMs += ms
            if (heardMs >= 1_000f) {
                heardMs -= 1_000f
                second = second % QUIET_SECONDS + 1
                dips[second % QUIET_SECONDS] = Float.MAX_VALUE
            }
            val slot = second % QUIET_SECONDS
            val quiet = db(steady)
            if (quiet < dips[slot]) dips[slot] = quiet
            var floor = dips[0]
            for (i in 1 until QUIET_SECONDS) if (dips[i] < floor) floor = dips[i]
            // A take that starts mid-word has only speech to go by: a floor over MAX_FLOOR_DBFS is never believed.
            val rest = maxOf(minOf(floor, MAX_FLOOR_DBFS) + OVER_FLOOR_DB, MIN_REST_DBFS, under)
            val now = db(power)
            nowDbfs = now
            // Two at a time: maxOf with four makes an array, on the recorder's writer thread.
            peak = maxOf(maxOf(now, peak - PEAK_FALL_DB_PER_S * ms / 1_000f), maxOf(MIN_PEAK_DBFS, rest + MIN_RANGE_DB))
            val part = ((now - rest) / (peak - rest)).coerceIn(0f, 1f)
            return part * part // more room between a soft sound and a strong one
        }

        private fun db(power: Float) = 10 * log10(power + 1e-10f)
    }

    /** One second-order Butterworth filter at 16 kHz. */
    private class Filter(hz: Float, high: Boolean) {
        private val b0: Float
        private val b1: Float
        private val b2: Float
        private val a1: Float
        private val a2: Float
        private var s1 = 0f
        private var s2 = 0f

        init {
            val w = 2 * PI * hz / 16_000
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            val edge = if (high) (1 + cos(w)) / 2 else (1 - cos(w)) / 2
            b0 = (edge / a0).toFloat()
            b1 = ((if (high) -2 else 2) * edge / a0).toFloat()
            b2 = b0
            a1 = (-2 * cos(w) / a0).toFloat()
            a2 = ((1 - alpha) / a0).toFloat()
        }

        fun next(x: Float): Float {
            val y = b0 * x + s1
            s1 = b1 * x - a1 * y + s2
            s2 = b2 * x - a2 * y
            return y
        }
    }

    private companion object {
        const val STEP_SAMPLES = 320 // 20 ms
        const val QUIET_SECONDS = 3
        const val MAX_FLOOR_DBFS = -45f
        const val OVER_FLOOR_DB = 8f
        const val MIN_REST_DBFS = -58f // under this is never speech
        const val LEAK_DB = 24f
        const val MIN_PEAK_DBFS = -40f
        const val MIN_RANGE_DB = 15f
        const val PEAK_FALL_DB_PER_S = 1.5f
    }
}
