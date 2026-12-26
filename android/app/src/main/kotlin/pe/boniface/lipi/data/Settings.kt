package pe.boniface.lipi.data

import android.content.SharedPreferences
import pe.boniface.lipi.core.models.Catalog
import pe.boniface.lipi.core.models.ModelFile
import pe.boniface.lipi.core.session.BubblePlacement
import pe.boniface.lipi.core.session.BubbleStyle
import pe.boniface.lipi.core.session.PreviewPlace
import pe.boniface.lipi.core.session.SoundCues
import pe.boniface.lipi.core.session.SoundSet
import pe.boniface.lipi.core.text.CustomWords

/** SharedPreferences "settings", one key per setting. */
class Settings(private val prefs: SharedPreferences) {
    /** A text under [key], or under the name it had before Lipi 0.12 until it is next written. */
    private fun saved(key: String): String? =
        prefs.getString(key, null) ?: prefs.getString(key.replaceFirst("lipi_", "handy_"), null)

    /** Key "selected_model", a [ModelFile.id]; null until the owner picks a model on the home screen. */
    var selectedModelId: String?
        get() = prefs.getString("selected_model", null)
        set(value) = prefs.edit().putString("selected_model", value).apply()

    /** The model takes use: the selected one, else Parakeet, also for an id the catalog no longer has. */
    val model: ModelFile get() = selectedModelId?.let(Catalog::byId) ?: Catalog.PARAKEET_UNIFIED_Q8

    /** Key "wifi_only": model downloads wait for Wi-Fi (an unmetered network). On until the owner turns it off. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", true)
        set(value) = prefs.edit().putBoolean("wifi_only", value).apply()

    /**
     * Key "custom_words", one entry per line: the words each take's text is corrected with (CustomWords). Always read
     * back through CustomWords.parse, so it has parse's shape whatever was stored; an entry with a comma reads back as two.
     */
    var customWords: List<String>
        get() = CustomWords.parse(prefs.getString("custom_words", null).orEmpty())
        set(value) = prefs.edit().putString("custom_words", value.joinToString("\n")).apply()

    /**
     * Keys "keep_days" and "keep_takes", 0 for no limit. By default 7 days and at most 200 takes, whichever comes first:
     * each take keeps its recording (about 1.9 MB a minute), so a short default keeps storage small.
     */
    var retention: Retention
        get() = Retention(prefs.getInt("keep_days", 7).takeIf { it > 0 }, prefs.getInt("keep_takes", 200).takeIf { it > 0 })
        set(value) = prefs.edit().putInt("keep_days", value.maxDays ?: 0).putInt("keep_takes", value.maxTakes ?: 0).apply()

    /**
     * Key "welcome_screen": the welcome screen to show next, by its name, so a flow left midway resumes there; null until
     * one is left. A name from an earlier order is mapped onto this one (ui.resumeAt); earlier builds kept an index in
     * their own order instead ([welcomeStepBefore]).
     */
    var welcomeScreen: String?
        get() = prefs.getString("welcome_screen", null)
        set(value) = prefs.edit().putString("welcome_screen", value).apply()

    /** Key "welcome_step", only read: where an earlier build's welcome screens were left, as an index in its order. */
    val welcomeStepBefore: Int get() = prefs.getInt("welcome_step", 0)

    /**
     * Key "accessibility_wait": when the owner tapped Agree and open settings on the bubble step (wall clock, ms), until
     * the app is back on screen (MainActivity ends it on its next resume); null otherwise. Kept here rather than in
     * memory, so the return still counts when Android ends the process while the owner is in its settings.
     */
    var accessibilityWait: Long?
        get() = prefs.getLong("accessibility_wait", 0L).takeIf { it > 0L }
        set(value) = prefs.edit().apply { if (value == null) remove("accessibility_wait") else putLong("accessibility_wait", value) }.apply()

    /**
     * Key "mic_asked": Android answered a microphone request before (any answer). After that, a refusal Android gives
     * without asking (no rationale) is final, "don't ask again" or a device policy, and only App info can grant it; the
     * first one may be a question dismissed with a tap outside, which can be asked again.
     */
    var micAsked: Boolean
        get() = prefs.getBoolean("mic_asked", false)
        set(value) = prefs.edit().putBoolean("mic_asked", value).apply()

    /** Key "welcome_done": the welcome screens were finished; they never open by themselves again. */
    var welcomeDone: Boolean
        get() = prefs.getBoolean("welcome_done", false)
        set(value) = prefs.edit().putBoolean("welcome_done", value).apply()

    /**
     * Keys "bubble_size" (a BubbleStyle.Size name) and "bubble_opacity" (percent while idle), BubbleStyle.RECOMMENDED
     * until the owner picks. A size a later build dropped reads as the recommended one; an opacity is kept between 30 and 100.
     */
    var bubbleStyle: BubbleStyle
        get() = BubbleStyle(
            BubbleStyle.Size.entries.firstOrNull { it.name == prefs.getString("bubble_size", null) } ?: BubbleStyle.RECOMMENDED.size,
            clampOpacity(prefs.getInt("bubble_opacity", BubbleStyle.RECOMMENDED.opacity)),
            // Key "bubble_size_dp": the slider's size, when the owner set one.
            prefs.getInt("bubble_size_dp", -1).takeIf { it in BubbleStyle.MIN_DP..BubbleStyle.MAX_DP },
        )
        set(value) = prefs.edit().putString("bubble_size", value.size.name).putInt("bubble_opacity", clampOpacity(value.opacity))
            .putInt("bubble_size_dp", value.dp ?: -1).apply()

    private fun clampOpacity(percent: Int) = percent.coerceIn(BubbleStyle.MIN_OPACITY, BubbleStyle.MAX_OPACITY)

    /**
     * Keys "bubble_x" and "bubble_y": where the owner last dropped the bubble, as BubblePlacement.Spot fractions, read
     * back between 0 and 1. Null until the first drag and after Reset position: the automatic spot beside the keyboard.
     */
    var bubbleSpot: BubblePlacement.Spot?
        get() {
            val x = prefs.getFloat("bubble_x", Float.NaN)
            val y = prefs.getFloat("bubble_y", Float.NaN)
            return if (x.isNaN() || y.isNaN()) null else BubblePlacement.Spot(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        }
        set(value) = prefs.edit().apply {
            if (value == null) remove("bubble_x").remove("bubble_y") else putFloat("bubble_x", value.x).putFloat("bubble_y", value.y)
        }.apply()

    /**
     * Key "bubble_over_keyboard": the bubble was last dropped with the keyboard open, so it stays exactly there, on the
     * keyboard too. False for a spot chosen with the keyboard closed: that one rises above a keyboard that opens.
     */
    var bubbleOverKeyboard: Boolean
        get() = prefs.getBoolean("bubble_over_keyboard", false)
        set(value) = prefs.edit().putBoolean("bubble_over_keyboard", value).apply()

    /** Key "dictionary_hint_done": Home's one-time card about the Dictionary was dismissed or used. */
    var dictionaryHintDone: Boolean
        get() = prefs.getBoolean("dictionary_hint_done", false)
        set(value) = prefs.edit().putBoolean("dictionary_hint_done", value).apply()

    /** Key "bubble_tuck": the small bubble, pushed past a side edge, hides half behind it until it is tapped. */
    var bubbleTuck: Boolean
        get() = prefs.getBoolean("bubble_tuck", true)
        set(value) = prefs.edit().putBoolean("bubble_tuck", value).apply()

    /** Key "bubble_tucked": the bubble is behind the edge now ([bubbleTuck]). */
    var bubbleTucked: Boolean
        get() = prefs.getBoolean("bubble_tucked", false)
        set(value) = prefs.edit().putBoolean("bubble_tucked", value).apply()

    /** Key "bubble_snap": after a drag the bubble goes to the nearer side edge. Off: it stays where it is dropped. */
    var bubbleSnap: Boolean
        get() = prefs.getBoolean("bubble_snap", false)
        set(value) = prefs.edit().putBoolean("bubble_snap", value).apply()

    /**
     * Keys "sounds_on" (off until the owner turns it on), "sounds_volume" (percent, 50 until picked) and "sounds_set"
     * (a SoundSet name, Handy until picked). A volume outside 10 to 100 reads as the nearest bound, so a stored 0 never
     * leaves the sounds on but silent; a set this build doesn't know (Drop or Marimba from an earlier build, or one a
     * later build adds) reads as Handy; a value of another type, under any of the three keys, reads as that key's
     * default.
     */
    var soundCues: SoundCues
        get() {
            // Read untyped: a typed getter throws on a value of another type, and the Settings screen reads this too.
            val stored = prefs.all
            return SoundCues(
                stored["sounds_on"] as? Boolean ?: false,
                (stored["sounds_volume"] as? Int ?: SoundCues.DEFAULT_VOLUME)
                    .coerceIn(SoundCues.MIN_VOLUME..SoundCues.MAX_VOLUME),
                SoundSet.entries.firstOrNull { it.name == stored["sounds_set"] } ?: SoundSet.HANDY,
            )
        }
        set(value) = prefs.edit()
            .putBoolean("sounds_on", value.on)
            .putInt("sounds_volume", value.volume)
            .putString("sounds_set", value.set.name)
            .apply()

    /**
     * Key "experimental_live_preview" (the live preview, experimental): while a take records, the words being
     * recognized show in a panel by the bubble; the text typed at the stop is the same either way. Read at each take's
     * start. The app offers no switch for it; tests and developers set it. A new key, so a "live_preview" = true left
     * by the settings row of an earlier build turns nothing on.
     */
    var livePreview: Boolean
        get() = prefs.getBoolean("experimental_live_preview", LIVE_PREVIEW_DEFAULT)
        set(value) = prefs.edit().putBoolean("experimental_live_preview", value).apply()

    /**
     * Key "live_preview_place": where the live preview shows, next to the bubble (the default) or in a strip at the top
     * of the screen. No settings row while the preview is experimental.
     */
    var livePreviewPlace: PreviewPlace
        get() = PreviewPlace.entries.firstOrNull { it.name == prefs.getString("live_preview_place", null) } ?: PreviewPlace.BUBBLE
        set(value) = prefs.edit().putString("live_preview_place", value.name).apply()

    /**
     * Keys "lipi_server_url" and "lipi_server_key": the owner's own Lipi server and this phone's device key. Empty
     * address (the default): every take runs on the phone. Set: takes go to the server first (engine.ServerEngine).
     */
    var serverUrl: String
        get() = saved("lipi_server_url").orEmpty()
        set(value) = prefs.edit().putString("lipi_server_url", value).apply()

    var serverKey: String
        get() = saved("lipi_server_key").orEmpty()
        set(value) = prefs.edit().putString("lipi_server_key", value).apply()

    /** Key "speech_source": where takes are transcribed (SpeechSource's name); a server first until the owner picks. */
    var speechSource: pe.boniface.lipi.engine.SpeechSource
        get() = pe.boniface.lipi.engine.SpeechSource.entries.firstOrNull { it.name == prefs.getString("speech_source", null) }
            ?: pe.boniface.lipi.engine.SpeechSource.SERVER_FIRST
        set(value) = prefs.edit().putString("speech_source", value.name).apply()

    /** Key "speech_computer": the computer that transcribes, through the server, by name; empty for the server itself. */
    var speechComputer: String
        get() = prefs.getString("speech_computer", null).orEmpty()
        set(value) = prefs.edit().putString("speech_computer", value).apply()

    /** Key "lipi_live_words": the words show beside the bubble while a server take runs. On by default. */
    var serverLiveWords: Boolean
        get() = prefs.getBoolean("lipi_live_words", prefs.getBoolean("handy_live_words", true))
        set(value) = prefs.edit().putBoolean("lipi_live_words", value).apply()

    /** Key "theme": the app's theme (Palette): the whole app, the bubble and its buttons. Palm leaf by default. */
    var palette: pe.boniface.lipi.core.session.Palette
        get() = pe.boniface.lipi.core.session.Palette.named(prefs.getString("theme", null))
        set(value) = prefs.edit().putString("theme", value.name).apply()

    /** Key "look": light, dark, or as the phone (ui.Look's name; the system keeps its own copy and applies it). */
    var look: pe.boniface.lipi.ui.Look
        get() = pe.boniface.lipi.ui.Look.named(prefs.getString("look", null))
        set(value) = prefs.edit().putString("look", value.name).apply()

    /** Key "bubble_hidden": the owner put the bubble away (dropped on the x, Hide bubble, or the tile). */
    var bubbleHidden: Boolean
        get() = prefs.getBoolean("bubble_hidden", false)
        set(value) = prefs.edit().putBoolean("bubble_hidden", value).apply()

    /** Key "bubble_outline": a thin light outline round the bubble and its buttons. Off by default. */
    var bubbleOutline: Boolean
        get() = prefs.getBoolean("bubble_outline", false)
        set(value) = prefs.edit().putBoolean("bubble_outline", value).apply()

    /** Key "bubble_volume_keys": while the bubble's buttons show, volume up works as the bubble and volume down as Enter. On by default. */
    var bubbleVolumeKeys: Boolean
        get() = prefs.getBoolean("bubble_volume_keys", true)
        set(value) = prefs.edit().putBoolean("bubble_volume_keys", value).apply()

    /** Key "voice_look": how the bubble shows the voice while it listens (VoiceLook). Ring by default. */
    var voiceLook: pe.boniface.lipi.core.session.VoiceLook
        get() = pe.boniface.lipi.core.session.VoiceLook.named(prefs.getString("voice_look", null))
        set(value) = prefs.edit().putString("voice_look", value.name).apply()

    /** Key "button_vibration": the bubble and its buttons buzz under the finger. On by default. */
    var buttonVibration: Boolean
        get() = prefs.getBoolean("button_vibration", true)
        set(value) = prefs.edit().putBoolean("button_vibration", value).apply()

    /** Key "pointer_way": what moves the computer's pointer besides a finger on the touchpad (a11y.PointerWay); null until picked. */
    var pointerWay: String?
        get() = prefs.getString("pointer_way", null)
        set(value) = prefs.edit().putString("pointer_way", value).apply()

    /** Key "air_mouse": the touchpad's Air button was left on, so the phone itself moves the pointer. Off by default. */
    var airMouse: Boolean
        get() = prefs.getBoolean("air_mouse", false)
        set(value) = prefs.edit().putBoolean("air_mouse", value).apply()

    /** Key "lipi_device_looks": each target's icon and label, as JSON (DeviceLooks). */
    var deviceLooksJson: String
        get() = saved("lipi_device_looks") ?: "{}"
        set(value) = prefs.edit().putString("lipi_device_looks", value).apply()

    /** Key "bubble_always": the bubble shows all the time, not only on a text box. On unless the owner turns it off. */
    var bubbleAlways: Boolean
        get() = prefs.getBoolean("bubble_always", true)
        set(value) = prefs.edit().putBoolean("bubble_always", value).apply()

    /** Key "bubble_active": the controls show around the bubble (a double tap switches). */
    var bubbleActive: Boolean
        get() = prefs.getBoolean("bubble_active", false)
        set(value) = prefs.edit().putBoolean("bubble_active", value).apply()

    /** Key "lipi_known": every computer the Lipi server has listed, online or not since. */
    var knownComputers: Set<String>
        get() = (prefs.getStringSet("lipi_known", null) ?: prefs.getStringSet("handy_known", null)).orEmpty()
        set(value) = prefs.edit().putStringSet("lipi_known", value).apply()

    /** Key "lipi_target": the computer takes go to, by its name on the Lipi server; empty for the phone. */
    var lipiTarget: String
        get() = saved("lipi_target").orEmpty()
        set(value) = prefs.edit().putString("lipi_target", value).apply()

    companion object {
        /**
         * Off: an experimental feature (since 2026-09-27). The code and its tests stay; the app doesn't offer it, since
         * the preview lags the speech and costs about 3 times the energy while dictating
         * (android/tools/live-phone-check.sh).
         */
        const val LIVE_PREVIEW_DEFAULT = false

        /** How long after Agree and open settings the service still brings the app back: 10 minutes. */
        const val ACCESSIBILITY_WAIT_MS = 10 * 60_000L

        /**
         * Whether an [accessibilityWait] set at [since] is still recent at [now]: at most [ACCESSIBILITY_WAIT_MS] old.
         * A later connect is not that trip's (a reboot, say), and a clock set back reads as stale.
         */
        fun recentWait(since: Long, now: Long): Boolean = now - since in 0..ACCESSIBILITY_WAIT_MS
    }
}
