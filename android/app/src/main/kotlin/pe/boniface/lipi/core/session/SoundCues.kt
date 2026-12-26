package pe.boniface.lipi.core.session

/**
 * Which pair of start and stop sounds plays: [HANDY] (Handy's marimba notes, see THIRD_PARTY_NOTICES.md) until the
 * owner picks, [TICK] (Lipi's own: a soft tick to start, two lower ticks to stop, made by tools/make-sounds.py), or
 * [POP] (Handy's pop sounds, the desktop app's third set).
 * Settings stores the name, so renaming a value puts the owner's pick back to the first.
 */
enum class SoundSet { HANDY, TICK, POP }

/** The start and stop sounds (Settings > Sounds): off by default; [volume] is a percent of the phone's media volume. */
data class SoundCues(val on: Boolean = false, val volume: Int = DEFAULT_VOLUME, val set: SoundSet = SoundSet.HANDY) {
    companion object {
        /**
         * The volume runs from 10 to 100 percent, in steps of 10 on the screen. It stops at 10 because a 0 would leave
         * the sounds on but silent, and the switch already turns them off.
         */
        const val MIN_VOLUME = 10
        const val MAX_VOLUME = 100

        /** The volume until the owner picks one, and the one the screen calls recommended. */
        const val DEFAULT_VOLUME = 50
    }
}
