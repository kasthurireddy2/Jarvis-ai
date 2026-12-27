package com.kasthuri.jarvis.ui

/** How the status bar looks while a session runs. Chosen in Settings; Full is the bar from before. */
enum class BarStyle(val id: String, val label: String, val about: String) {
    FULL("full", "Full bar", "Everything on top, like before"),
    PILL("pill", "Pill", "Small and movable, tap to open"),
    ISLAND("island", "Island", "Black pill around the camera");

    companion object {
        fun of(id: String?): BarStyle = entries.firstOrNull { it.id == id } ?: FULL
    }
}
