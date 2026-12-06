package com.wizscreensync.app.network

/** Represents a discovered WiZ bulb on the local network. */
data class WizBulb(
    val ip: String,
    val mac: String,
    val name: String
) {
    val displayName: String
        get() = if (name.isBlank() || name == "WiZ Bulb" || name == "unknown") {
            "WiZ ($ip)"
        } else {
            "$name ($ip)"
        }
}
