package io.github.kabrapratik28.thumbfree.engine

/** Where takes are transcribed, which the owner picks in Settings > Speech. */
enum class SpeechSource {
    /** The Handy server, and the phone's own model when the server can't be reached. */
    SERVER_FIRST,

    /** The Handy server alone: no model loads on the phone, and a take fails while the server is away. */
    SERVER_ONLY,

    /** The phone's own model alone. The server still links the phone to the computers, if set. */
    PHONE,
}

/** What the Handy server is used for, read by code that has no settings at hand. Set by AppGraph. */
object ServerMode {
    /** A server address and device key are set: computers can be typed on. */
    @Volatile var isSet: () -> Boolean = { false }

    /** Where takes are transcribed. */
    @Volatile var source: () -> SpeechSource = { SpeechSource.PHONE }

    /** The live words beside the bubble come from the server. */
    @Volatile var liveWords: () -> Boolean = { true }

    /** Takes go to the server: it is set and the owner didn't pick the phone alone. */
    fun transcribes(): Boolean = isSet() && source() != SpeechSource.PHONE

    /** The model path a take gets when the server is set and no model is on the phone (ServerEngine knows it). */
    const val NO_LOCAL_MODEL = "handy-server:no-local-model"
}
