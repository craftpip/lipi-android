package io.github.kabrapratik28.thumbfree.engine

/**
 * Whether the owner set a Handy server. With one set, a model on the phone is optional: takes go to the server, and a
 * downloaded model is only the fallback for when it can't be reached. AppGraph points [isSet] at the settings.
 */
object ServerMode {
    @Volatile var isSet: () -> Boolean = { false }

    /** The model path a take gets when the server is set and no model is on the phone (ServerEngine knows it). */
    const val NO_LOCAL_MODEL = "handy-server:no-local-model"
}
