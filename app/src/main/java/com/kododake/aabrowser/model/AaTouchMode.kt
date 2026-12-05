package com.kododake.aabrowser.model

enum class AaTouchMode(
    val storageKey: String,
    val label: String,
    val summary: String
) {
    RELATIVE_TOUCH(
        "relative_touch",
        "Classic touch",
        "Current delta-based touch synthesis. Best when you want the original Android Auto behaviour."
    ),
    CURSOR_TRACKPAD(
        "cursor_trackpad",
        "Cursor trackpad",
        "Always show a cursor. Scroll moves it, tap clicks it, and Drag keeps the finger down while you move."
    );

    companion object {
        fun fromKey(key: String?): AaTouchMode =
            entries.firstOrNull { it.storageKey == key } ?: RELATIVE_TOUCH
    }
}