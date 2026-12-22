package com.watermelon.domain.model

/** Streaming audio quality. YouTube offers roughly 48–160 kbps audio to most accounts. */
enum class StreamQuality(val label: String, val description: String) {
    AUTO("Auto", "High on Wi-Fi, Medium on mobile data"),
    LOW("Low", "About 50 kbps · saves the most data"),
    MEDIUM("Medium", "About 70–96 kbps"),
    HIGH("High", "About 128–160 kbps"),
    MAXIMUM("Maximum", "Best available · uses the most data");

    companion object {
        fun fromKey(key: String?): StreamQuality = entries.firstOrNull { it.name == key } ?: AUTO
    }
}
