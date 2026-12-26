package pe.boniface.lipi.a11y

import androidx.core.graphics.ColorUtils
import pe.boniface.lipi.core.session.Palette

/**
 * A bubble theme's muted colours, for what the bubble says rather than its buttons: the live words' panel, a take's chip
 * and the not-ready card. By day the theme's pale tint with ink words; at night a dark grey with a little of the disc's
 * hue and pale words. Every text colour keeps 4.5:1 on [surface] (PreviewPanelTest).
 */
class QuietColors private constructor(val surface: Int, val ink: Int, val tentative: Int, val edge: Int, val action: Int) {
    companion object {
        /** [tentative] is for words not settled yet, [action] for a word to tap. */
        fun of(theme: Palette, night: Boolean): QuietColors {
            if (!night) return QuietColors(theme.soft, theme.ink, theme.muted, theme.container, theme.buttons)
            val surface = ColorUtils.blendARGB(0xFF2A2A2A.toInt(), theme.accent, 0.22f)
            return QuietColors(surface, theme.ground, theme.container, ColorUtils.blendARGB(surface, theme.ground, 0.18f), theme.container)
        }
    }
}
