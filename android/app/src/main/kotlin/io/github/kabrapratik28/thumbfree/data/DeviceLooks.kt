package io.github.kabrapratik28.thumbfree.data

import io.github.kabrapratik28.thumbfree.R
import org.json.JSONObject

/**
 * How each target looks to the owner: an icon (a key of [ICONS]) and a label, keyed by the device's name on the Handy server.
 * The phone is [PHONE]. Stored in Settings as JSON, key "handy_device_looks".
 */
class DeviceLooks(private val settings: Settings) {
    /** One target's look. */
    data class Look(val icon: String, val label: String)

    fun of(name: String): Look {
        val saved = runCatching { JSONObject(settings.deviceLooksJson).optJSONObject(name) }.getOrNull()
        val default = defaultFor(name)
        return Look(
            saved?.optString("icon")?.takeIf { it in ICONS } ?: default.icon,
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

        /** The icons offered in Settings, by key, and their drawables. */
        val ICONS = linkedMapOf(
            "desktop" to R.drawable.ic_dev_desktop,
            "laptop" to R.drawable.ic_dev_laptop,
            "phone" to R.drawable.ic_dev_phone,
            "tv" to R.drawable.ic_dev_tv,
        )

        /** The drawable for an icon key; a key from an older build (an emoji) reads as a desktop. */
        fun drawable(icon: String): Int = ICONS[icon] ?: R.drawable.ic_dev_desktop

        fun defaultFor(name: String) = when {
            name == PHONE -> Look("phone", "Phone")
            name.contains("mac", ignoreCase = true) || name.contains("lap", ignoreCase = true) -> Look("laptop", name)
            else -> Look("desktop", name)
        }
    }
}
