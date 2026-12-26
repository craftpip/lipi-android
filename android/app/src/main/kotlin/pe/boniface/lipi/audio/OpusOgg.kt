package pe.boniface.lipi.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.system.Os
import android.system.OsConstants
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Speech packed for a slow connection: Ogg Opus, about a tenth of the same WAV. With the phone's own encoder, in memory:
 * no copy of the audio is written to storage.
 */
object OpusOgg {
    private const val RATE = 16_000
    private const val BIT_RATE = 24_000
    private const val TAIL = RATE / 10 * 2 // 100 ms of silence: the encoder holds the last few ms back
    private const val WAIT_US = 10_000L
    private const val IDLE_ROUNDS = 300 // 3 s without a step forward: a stuck encoder

    /** [pcm], 16 kHz mono PCM16 little-endian, as an Ogg Opus file. Blocking. Throws when the phone can't. */
    fun encode(pcm: ByteArray): ByteArray {
        val input = pcm.copyOf(pcm.size + TAIL)
        val file = Os.memfd_create("take", 0)
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_COMPLEXITY, 2) // the default, 10, takes far longer for speech no clearer
                setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                val muxer = MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
                try {
                    pump(codec, muxer, input)
                    muxer.stop()
                } finally {
                    muxer.release()
                }
            } finally {
                codec.release()
            }
            Os.lseek(file, 0, OsConstants.SEEK_SET)
            return FileInputStream(file).readBytes()
        } finally {
            Os.close(file)
        }
    }

    private fun pump(codec: MediaCodec, muxer: MediaMuxer, input: ByteArray) {
        val info = MediaCodec.BufferInfo()
        var at = 0
        var ended = false
        var track = -1
        var idle = 0
        while (true) {
            var moved = false
            if (!ended) {
                val index = codec.dequeueInputBuffer(0)
                if (index >= 0) {
                    val buffer: ByteBuffer = codec.getInputBuffer(index)!!
                    val n = minOf(buffer.remaining(), input.size - at)
                    buffer.put(input, at, n)
                    val timeUs = at / 2 * 1_000_000L / RATE
                    at += n
                    ended = at == input.size
                    codec.queueInputBuffer(index, 0, n, timeUs, if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    moved = true
                }
            }
            val out = codec.dequeueOutputBuffer(info, if (moved) 0 else WAIT_US)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
                moved = true
            } else if (out >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    muxer.writeSampleData(track, codec.getOutputBuffer(out)!!, info)
                }
                codec.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                moved = true
            }
            idle = if (moved) 0 else idle + 1
            check(idle < IDLE_ROUNDS) { "the encoder is stuck" }
        }
    }
}
