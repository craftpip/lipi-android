package io.github.kabrapratik28.thumbfree.a11y

/** The ripples look's drops: one starts when the voice rises past the last, and each lives [LIFE_MS]. */
object Ripples {
    class Drop(val born: Long, val strength: Float)

    const val LIFE_MS = 1100L
    private const val GAP_MS = 180L     // at most one drop this often
    private const val QUIET = 0.12f     // below this level, no drop

    /** Starts a drop in [drops] when [level] is loud enough and the last drop is [GAP_MS] old; drops the dead ones. */
    fun emit(drops: MutableList<Drop>, level: Float, now: Long) {
        drops.removeAll { now - it.born > LIFE_MS || now < it.born }
        val last = drops.lastOrNull()
        if (level < QUIET) return
        if (last != null && now - last.born < GAP_MS) return
        drops += Drop(now, (0.35f + 0.65f * kotlin.math.sqrt(level)).coerceAtMost(1f))
    }
}
