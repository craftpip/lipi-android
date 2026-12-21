package io.github.kabrapratik28.thumbfree.core.session

/** The bubble's size and how solid it is while idle, which the owner sets in Settings. */
data class BubbleStyle(val size: Size, val opacity: Int, val dp: Int? = null) {
    /** The art's side: the slider's [dp] when set, else the size step's. */
    val artDp: Int get() = dp ?: size.artDp

    /** How big the bubble art is drawn. MEDIUM is the size it had before the setting; LARGE is recommended. */
    enum class Size(val artDp: Int) { SMALL(40), MEDIUM(48), LARGE(60), EXTRA_LARGE(72) }

    /** The touch target's side: the art's, never under 48 dp, so a small bubble stays easy to hit. */
    val touchDp: Int get() = maxOf(artDp, MIN_TOUCH_DP)

    companion object {
        const val MIN_TOUCH_DP = 48

        /** The size slider's range, in dp, and the step it moves in. */
        const val MIN_DP = 36
        const val MAX_DP = 88
        const val STEP_DP = 2

        /** The size step nearest [dp], for what scales by step (the preview panel's text). */
        fun sizeFor(dp: Int): Size = Size.entries.minBy { kotlin.math.abs(it.artDp - dp) }

        /**
         * Opacity while idle, in percent; Settings shows 100 minus it, the transparency. Recording is always fully opaque,
         * so its red ring shows.
         */
        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 100

        /** Large and 80% opaque (20% transparent) while idle, by design; installs that saved a style keep it. */
        val RECOMMENDED = BubbleStyle(Size.LARGE, 80)
    }
}
