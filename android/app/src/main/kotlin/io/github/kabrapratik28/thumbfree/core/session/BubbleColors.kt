package io.github.kabrapratik28.thumbfree.core.session

/**
 * The bubble's colours (Settings > Bubble > Colours): its disc, and its mark (the pencil, the stop square and the voice
 * looks). The red listening ring keeps its red in every one, so red always means it listens.
 */
enum class BubbleColors(val disc: Int, val mark: Int) {
    PALM(0xFF17573D.toInt(), 0xFFD3F36B.toInt()),
    FOREST(0xFF10291F.toInt(), 0xFFD3F36B.toInt()),
    OCEAN(0xFF2438D6.toInt(), 0xFFFFFFFF.toInt()),
    LAGOON(0xFF0E7C86.toInt(), 0xFFE6FFF9.toInt()),
    PLUM(0xFF5B2A86.toInt(), 0xFFFFD6F5.toInt()),
    BERRY(0xFFB0245C.toInt(), 0xFFFFE3EC.toInt()),
    SUNSET(0xFFE8742A.toInt(), 0xFF2A1406.toInt()),
    SAND(0xFFF2E6C9.toInt(), 0xFF10291F.toInt()),
    GRAPHITE(0xFF222222.toInt(), 0xFFFFFFFF.toInt()),
    ;

    companion object {
        val DEFAULT = PALM

        /** A stored name read back; one a later build no longer knows reads as the default. */
        fun named(name: String?): BubbleColors = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
