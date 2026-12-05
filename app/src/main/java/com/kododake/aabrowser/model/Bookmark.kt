package com.kododake.aabrowser.model

/**
 * Per-bookmark user-agent / desktop-mode override.
 * NULL_OVERRIDE = follow the global app setting.
 */
enum class UaMode(val storageKey: String, val label: String) {
    NULL_OVERRIDE("global", "Global"),
    MOBILE_CHROME("mobile_chrome", "Mobile Chrome"),
    DESKTOP_CHROME("desktop_chrome", "Desktop Chrome"),
    MOBILE_SAFARI("mobile_safari", "Mobile Safari"),
    DESKTOP_SAFARI("desktop_safari", "Desktop Safari");

    companion object {
        fun fromKey(key: String?): UaMode =
            values().firstOrNull { it.storageKey == key } ?: NULL_OVERRIDE
    }
}

data class Bookmark(
    val url: String,
    val icon: String = DEFAULT_ICON,
    /** Custom user label. Empty string = fall back to the URL's domain at display time. */
    val label: String = "",
    /** Per-bookmark UA / desktop-mode override. NULL_OVERRIDE = global setting. */
    val uaMode: UaMode = UaMode.NULL_OVERRIDE,
    /**
     * When true, the AA WebView uses hardware layer + lockHardwareCanvas() so that
     * hardware-composited video frames (YouTube, Plex…) are captured and shown on the
     * car display. In normal mode the cheaper software-layer path is used.
     */
    val videoMode: Boolean = false
) {
    companion object {
        const val DEFAULT_ICON = "🔖"

        /**
         * Emoji palette for the icon-picker (6 columns, scrollable).
         * Grouped by category for easier scanning on a small car screen.
         */
        val ICON_PALETTE = listOf(
            // 🌐 Internet & Tech
            "🔍", "🌐", "📧", "💻", "🖥️", "📱",
            "🖨️", "⌨️", "💾", "📡", "🔌", "🔋",
            // 🎬 Entertainment
            "🎵", "🎶", "🎸", "🎹", "🎤", "🎧",
            "🎬", "🍿", "🎭", "🎨", "📺", "📷",
            // 🎮 Gaming & Sports
            "🎮", "🕹️", "⚽", "🏀", "🎾", "🎱",
            "🏆", "🥇", "🎯", "🎲", "♟️", "🎳",
            // 🛒 Shopping & Finance
            "🛒", "🛍️", "💰", "💳", "🏦", "📈",
            "📊", "💵", "💎", "🏷️", "🎁", "📦",
            // ✈️ Food & Travel
            "🍕", "🍔", "☕", "🍺", "🌮", "🍣",
            "✈️", "🚗", "🚂", "🗺️", "🌍", "🏖️",
            // 🔧 Work & Tools
            "💼", "📋", "📌", "🔧", "⚙️", "🏗️",
            "🔬", "💡", "📐", "✂️", "🗝️", "🔐",
            // 📚 Education
            "📚", "📖", "🎓", "🏫", "✏️", "📝",
            "🔭", "⚗️", "🧬", "🧪", "🖊️", "📜",
            // 💬 Social & Comms
            "💬", "📢", "👥", "❤️", "👍", "🤝",
            "🗨️", "📣", "📰", "🗞️", "🔔", "📩",
            // 🌿 Nature & Weather
            "🌸", "🌿", "🌊", "☀️", "🌙", "🌈",
            "🌋", "❄️", "⚡", "🔥", "🌺", "🍀",
            // 🏠 Places
            "🏠", "🏢", "🏛️", "🏥", "🏪", "🏨",
            "⛪", "🏟️", "🎪", "🚀", "🤖", "🛡️",
            // 📁 Files & Misc
            "🔖", "📁", "🗂️", "📓", "🗃️", "📂",
            "⭐", "🌟", "🎗️", "🏴", "🚩", "🎠",
            // 📅 Time & Productivity
            "📅", "📆", "🗓️", "⏰", "🕐", "⌚",
            "✅", "☑️", "📋", "🗒️", "🗑️", "⏱️",
            // 🎬 Video & Quiz
            "▶️", "⏯️", "📹", "🎥", "📡", "🔴",
            "❓", "🧩", "🏅", "🎖️", "🥈", "🎰",
            // ⛽ Energy & Hands
            "⛽", "🛢️", "💨", "🌬️", "⚡", "🔆",
            "📻", "📟", "🤲", "👐", "🙌", "👏",
            "🗒️", "📎", "🖇️", "✂️", "🧲", "🪝"
        )
    }
}
