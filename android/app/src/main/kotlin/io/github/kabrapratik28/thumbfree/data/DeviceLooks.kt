package io.github.kabrapratik28.thumbfree.data

import org.json.JSONObject

/**
 * How each target looks to the owner: an icon (an emoji) and a label, keyed by the device's name on the Handy server.
 * The phone is [PHONE]. Stored in Settings as JSON, key "handy_device_looks".
 */
class DeviceLooks(private val settings: Settings) {
    /** One target's look. */
    data class Look(val icon: String, val label: String)

    fun of(name: String): Look {
        val saved = runCatching { JSONObject(settings.deviceLooksJson).optJSONObject(name) }.getOrNull()
        val default = defaultFor(name)
        return Look(
            saved?.optString("icon")?.takeIf { it.isNotBlank() } ?: default.icon,
            saved?.optString("label")?.takeIf { it.isNotBlank() } ?: default.label,
        )
    }

    fun set(name: String, look: Look) {
        val all = runCatching { JSONObject(settings.deviceLooksJson) }.getOrDefault(JSONObject())
        all.put(name, JSONObject().put("icon", look.icon).put("label", look.label))
        settings.deviceLooksJson = all.toString()
    }

    companion object {
        /** The phone's key among the looks: no name on the server can start with a colon. */
        const val PHONE = ":phone"

        /** The icons offered in Settings. */
        val ICONS = listOf("\uD83D\uDDA5\uFE0F", "\uD83D\uDCBB", "\uD83C\uDF4E", "\uD83D\uDC27", "\uD83C\uDFAE", "\uD83C\uDFE0", "\u2328\uFE0F", "\uD83D\uDCF1")

        fun defaultFor(name: String) = when {
            name == PHONE -> Look("\uD83D\uDCF1", "Phone")
            name.contains("mac", ignoreCase = true) -> Look("\uD83C\uDF4E", name)
            name.contains("lap", ignoreCase = true) -> Look("\uD83D\uDCBB", name)
            else -> Look("\uD83D\uDDA5\uFE0F", name)
        }
    }
}
