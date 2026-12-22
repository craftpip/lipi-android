package io.github.kabrapratik28.thumbfree.core.session

/**
 * The bubble's theme (Settings > Bubble > Bubble theme); the app itself stays Palm leaf. A theme dresses all the bubble
 * shows: the [accent] disc with the [mark] on it (the pencil, the stop square, the voice looks), the buttons beside it
 * ([buttons], made from the disc, with [mark] glyphs), the words' white pill edged in [line] with [ink] text, and the X
 * in the buttons' colour, and the [ring] that shows it listens, a colour of its own that stands out from the disc.
 */
enum class Palette(
    val accent: Int, val mark: Int, val ink: Int, val ground: Int,
    val muted: Int, val soft: Int, val container: Int, val line: Int, val pressed: Int,
    val ring: Int,
) {
    PALM(0xFF17573D.toInt(), 0xFFD3F36B.toInt(), 0xFF10291F.toInt(), 0xFFEDF4EC.toInt(),
        0xFF4B6458.toInt(), 0xFFDDEBDD.toInt(), 0xFFA9CBB1.toInt(), 0xFFD2E0D3.toInt(), 0xFF2A5E47.toInt(), 0xFFE4453A.toInt()),
    FOREST(0xFF10291F.toInt(), 0xFFD3F36B.toInt(), 0xFF2F5A45.toInt(), 0xFFE9EFEA.toInt(),
        0xFF485C52.toInt(), 0xFFD8E3DB.toInt(), 0xFF9FB8A8.toInt(), 0xFFCFDCD3.toInt(), 0xFF437560.toInt(), 0xFFFF6B57.toInt()),
    OCEAN(0xFF34527F.toInt(), 0xFFE3ECF8.toInt(), 0xFF0F1A4A.toInt(), 0xFFECF0FB.toInt(),
        0xFF4A5480.toInt(), 0xFFDCE2F7.toInt(), 0xFFB5C0F2.toInt(), 0xFFD3DAF3.toInt(), 0xFF2A3A86.toInt(), 0xFFF2B451.toInt()),
    LAGOON(0xFF2F6E73.toInt(), 0xFFE2F4F1.toInt(), 0xFF06363B.toInt(), 0xFFE8F4F4.toInt(),
        0xFF3F6467.toInt(), 0xFFD5EAEA.toInt(), 0xFFA6D6D8.toInt(), 0xFFCDE5E6.toInt(), 0xFF15646B.toInt(), 0xFFFF7A59.toInt()),
    PLUM(0xFF5C4A6E.toInt(), 0xFFEBDDF2.toInt(), 0xFF2A1240.toInt(), 0xFFF3EEF8.toInt(),
        0xFF62507A.toInt(), 0xFFE7DDF1.toInt(), 0xFFCDB6E3.toInt(), 0xFFE2D6EE.toInt(), 0xFF4E2A72.toInt(), 0xFFF5B83D.toInt()),
    BERRY(0xFF8A4A5E.toInt(), 0xFFF6E1E7.toInt(), 0xFF3D0A20.toInt(), 0xFFF9EEF2.toInt(),
        0xFF7A4A5C.toInt(), 0xFFF2DCE5.toInt(), 0xFFEBB3C8.toInt(), 0xFFF0D4DF.toInt(), 0xFF6E1A3D.toInt(), 0xFFFFB547.toInt()),
    SUNSET(0xFFB0643E.toInt(), 0xFFFBEEDF.toInt(), 0xFF2A1406.toInt(), 0xFFFBF1E9.toInt(),
        0xFF7A5A44.toInt(), 0xFFF5E2D3.toInt(), 0xFFF4C6A3.toInt(), 0xFFF1DCCB.toInt(), 0xFF5A3218.toInt(), 0xFF3E8A8F.toInt()),
    SAND(0xFFE6D3AE.toInt(), 0xFF4A3418.toInt(), 0xFF2B1F0E.toInt(), 0xFFF7F2E6.toInt(),
        0xFF6B5D45.toInt(), 0xFFEEE6D3.toInt(), 0xFFDCCBA4.toInt(), 0xFFE8DEC8.toInt(), 0xFF56411F.toInt(), 0xFFD2553A.toInt()),
    GRAPHITE(0xFF1C1C1E.toInt(), 0xFFFFFFFF.toInt(), 0xFF48484C.toInt(), 0xFFF0F0F0.toInt(),
        0xFF5C5C5C.toInt(), 0xFFE3E3E3.toInt(), 0xFFC9C9C9.toInt(), 0xFFDDDDDD.toInt(), 0xFF636366.toInt(), 0xFFFF453A.toInt()),
    ;

    /**
     * The buttons beside the bubble, made from the disc so they belong with it and still stand apart: the disc's hue,
     * deeper (a light or mid disc) or lighter (a near-black disc). Their glyphs are the [mark].
     */
    val buttons: Int get() = shade(accent, pressed = false)

    /** The outline (Settings > Bubble > Outline): the theme's mark, see-through, so it is a soft edge of the theme's own. */
    val edge: Int get() = (glyph and 0x00FFFFFF) or (0x66 shl 24)

    /** The buttons' glyphs: the mark, or on a light disc (whose mark is dark) the disc's own pale colour. */
    val glyph: Int get() = if (hsl(accent).third > 0.6f) accent else mark

    /** A button under the finger: halfway from [buttons] back to the disc. */
    val buttonsPressed: Int get() = shade(accent, pressed = true)

    companion object {
        val DEFAULT = PALM

        private fun shade(argb: Int, pressed: Boolean): Int {
            val (h, s, l) = hsl(argb)
            // A light disc gets deep buttons (with its own pale colour for glyphs); a mid one half its lightness.
            val deep = if (l > 0.6f) l * 0.36f else if (l > 0.16f) l * 0.5f else l + 0.16f
            val sat = s * 0.85f
            // Pressed turns back toward the disc: up from the deep shade, or further up from a lifted one.
            val lift = if (!pressed) deep else if (l > 0.16f) (deep + l) / 2 else deep + 0.08f
            return fromHsl(h, sat, lift.coerceIn(0.04f, 0.9f))
        }

        internal fun hsl(argb: Int): Triple<Float, Float, Float> {
            val r = (argb shr 16 and 0xFF) / 255f; val g = (argb shr 8 and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
            val max = maxOf(r, g, b); val min = minOf(r, g, b); val l = (max + min) / 2
            if (max == min) return Triple(0f, 0f, l)
            val d = max - min
            val s = if (l > 0.5f) d / (2 - max - min) else d / (max + min)
            val h = when (max) {
                r -> ((g - b) / d + (if (g < b) 6 else 0)) / 6
                g -> ((b - r) / d + 2) / 6
                else -> ((r - g) / d + 4) / 6
            }
            return Triple(h, s, l)
        }

        private fun fromHsl(h: Float, s: Float, l: Float): Int {
            fun hue(p: Float, q: Float, t0: Float): Float {
                val t = (t0 + 1) % 1
                return when {
                    t < 1f / 6 -> p + (q - p) * 6 * t
                    t < 1f / 2 -> q
                    t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6
                    else -> p
                }
            }
            val (r, g, b) = if (s == 0f) Triple(l, l, l) else {
                val q = if (l < 0.5f) l * (1 + s) else l + s - l * s
                val p = 2 * l - q
                Triple(hue(p, q, h + 1f / 3), hue(p, q, h), hue(p, q, h - 1f / 3))
            }
            fun c(v: Float) = (v * 255 + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
        }

        /** Whether the bubble, its buttons and its X wear a thin outline: the theme's [edge]. */
        @Volatile var outlined: Boolean = false

        /** The theme the bubble's windows draw in now; the bubble sets it when it is made and on a change. */
        @Volatile var current: Palette = DEFAULT

        /** A stored name read back; one a later build no longer knows reads as the default. */
        fun named(name: String?): Palette = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
