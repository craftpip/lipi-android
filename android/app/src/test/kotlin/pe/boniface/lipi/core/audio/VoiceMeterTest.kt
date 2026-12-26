package pe.boniface.lipi.core.audio

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import pe.boniface.lipi.core.session.VoiceMotion
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Test

class VoiceMeterTest {
    private val random = java.util.Random(1)

    private fun pcm(ms: Int, sample: (Int) -> Double) = ShortArray(ms * 16) { (sample(it) * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    private fun noise(dbfs: Int, ms: Int) = pcm(ms) { random.nextGaussian() * 10.0.pow(dbfs / 20.0) }
    private fun tone(hz: Int, dbfs: Int, ms: Int) = pcm(ms) { sin(2 * PI * hz * it / 16_000) * 1.414 * 10.0.pow(dbfs / 20.0) }

    private fun VoiceMeter.hearAll(samples: ShortArray) = buildList { hear(samples, samples.size) { add(it) } }

    @Test
    fun aRoomsNoiseRestsAndSpeechOverItShowsAtOnce() {
        for (room in listOf(-65, -50, -40)) {
            val meter = VoiceMeter()
            val quiet = meter.hearAll(noise(room, 6_000)).drop(5)
            for (v in quiet) assertWithMessage("room $room: $v").that(listOf(v.level, v.low, v.open, v.bright, v.hiss).max()).isLessThan(0.1f)
            assertThat(meter.hearAll(noise(-20, 40)).last().level).isGreaterThan(0.5f) // within 40 ms
            assertThat(meter.hearAll(noise(room, 40)).last().level).isLessThan(0.1f) // and gone as fast
        }
    }

    @Test
    fun eachKindOfSoundMovesItsOwnPart() {
        fun heard(hz: Int) = VoiceMeter().run {
            hearAll(noise(-65, 1_000))
            hearAll(tone(hz, -25, 200)).last()
        }
        heard(200).run { assertThat(low).isGreaterThan(0.8f); assertThat(maxOf(bright, hiss)).isLessThan(0.3f) }
        heard(600).run { assertThat(open).isGreaterThan(0.8f); assertThat(hiss).isLessThan(0.3f) }
        heard(1_500).run { assertThat(bright).isGreaterThan(0.8f); assertThat(low).isLessThan(0.3f) }
        heard(5_000).run { assertThat(hiss).isGreaterThan(0.8f); assertThat(maxOf(low, open)).isLessThan(0.3f) }
    }

    @Test
    fun aSoftVoiceMovesItAsALoudOneDoes() {
        for (dbfs in listOf(-35, -15)) {
            val meter = VoiceMeter()
            meter.hearAll(noise(-65, 1_000))
            assertThat(meter.hearAll(tone(600, dbfs, 200)).last().level).isGreaterThan(0.8f)
        }
    }

    @Test
    fun theBubbleFollowsWithinTwoFramesAndSettlesSmoothly() {
        val motion = VoiceMotion()
        repeat(2) { motion.follow(Voice.even(1f), 16f) }
        assertThat(motion.level).isGreaterThan(0.8f)
        motion.follow(Voice.SILENT, 16f)
        assertThat(motion.level).isGreaterThan(0.6f) // no jump down
        repeat(30) { motion.follow(Voice.SILENT, 16f) }
        assertThat(motion.moving).isFalse() // at rest within half a second
    }
}
