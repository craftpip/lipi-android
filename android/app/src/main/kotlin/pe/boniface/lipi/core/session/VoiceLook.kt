package pe.boniface.lipi.core.session

/**
 * How the bubble shows your voice while it listens, inside its green disc (Settings > Bubble > While you talk). The red
 * ring outside the disc shows in every look: it says the bubble listens, this says how loud.
 */
enum class VoiceLook {
    RING,    // a lime arc round the inside of the disc, as long as the voice is loud
    BARS,    // four bars, one for each kind of sound: hum, open vowel, bright vowel, s
    WAVE,    // a line across the disc that takes the voice\'s shape: long waves for hums, fine ripples for an s
    BLOB,    // a soft shape of three layers that swells with the voice and bends its own way for each kind of sound
    PULSE,   // a core and two rings, for hums, vowels and s sounds, on a disc that swells
    NONE,    // only the pencil and the red ring
    ;

    /**
     * Whether a long take shows the square stop mark in the middle. The looks that fill the middle keep it for
     * themselves: the red ring says it listens, and a tap still stops.
     */
    val showsStop: Boolean get() = this == RING || this == NONE

    /** Whether the pencil gives way to the look while the bubble listens. */
    val hidesPencil: Boolean get() = this == BARS || this == WAVE || this == PULSE || this == BLOB

    companion object {
        val DEFAULT = RING

        /** A stored name read back; one a later build no longer knows reads as the default. */
        fun named(name: String?): VoiceLook = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
