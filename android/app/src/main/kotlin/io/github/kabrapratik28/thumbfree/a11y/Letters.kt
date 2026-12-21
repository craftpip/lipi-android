package io.github.kabrapratik28.thumbfree.a11y

import kotlin.math.sqrt

/**
 * The letters look: while you talk, letters float up out of the pencil and fade, more and bigger when loud. One starts
 * when the voice is loud enough and the last is [GAP_MS] old; each lives [LIFE_MS].
 */
object Letters {
    /** Lipi means script: Latin and Devanagari both. */
    val GLYPHS = arrayOf("a", "अ", "k", "क", "l", "ल", "p", "प", "i", "ि", "e", "म")

    class Letter(val born: Long, val strength: Float, val glyph: String, val drift: Float)

    const val LIFE_MS = 1300L
    private const val GAP_MS = 150L
    private const val QUIET = 0.1f
    private var next = 0

    fun emit(letters: MutableList<Letter>, level: Float, now: Long) {
        letters.removeAll { now - it.born > LIFE_MS || now < it.born }
        if (level < QUIET) return
        val last = letters.lastOrNull()
        if (last != null && now - last.born < GAP_MS) return
        next = (next + 5) % GLYPHS.size // a spread of letters, not a run of the same
        val drift = ((now / 37) % 7 - 3) / 3f // -1..1, left or right
        letters += Letter(now, (0.4f + 0.6f * sqrt(level)).coerceAtMost(1f), GLYPHS[next], drift)
    }
}
