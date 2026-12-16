package com.example.core.sync

import java.util.Locale
import kotlin.math.pow

object WatchFaceColors {
    fun preview(config: WatchFaceConfig, target: String, raw: String): WatchFaceConfig {
        val color = requireNotNull(hex(raw))
        return when (target) {
            "Hour" -> config.copy(hourColor = color, preset = "custom")
            "Minute" -> config.copy(minuteColor = color, preset = "custom")
            "Second" -> config.copy(secondColor = color, preset = "custom")
            else -> error("Unknown preview color target")
        }
    }

    fun hex(raw: String): String? {
        val value = raw.trim().removePrefix("#")
        if (!value.matches(Regex("[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"))) return null
        return "#" + (if (value.length == 6) "ff$value" else value).lowercase(Locale.ROOT)
    }

    fun rgb(raw: String): String? {
        val parts = raw.trim().split(',').map { it.trim().toIntOrNull() }
        if (parts.size != 3 || parts.any { it == null || it !in 0..255 }) return null
        return "#ff" + parts.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun contrastOnBlack(raw: String): Double? {
        val color = hex(raw)?.removePrefix("#")?.toLong(16) ?: return null
        val alpha = ((color shr 24) and 255) / 255.0
        fun linear(shift: Int): Double {
            val component = ((color shr shift) and 255) / 255.0 * alpha
            return if (component <= 0.04045) component / 12.92 else ((component + 0.055) / 1.055).pow(2.4)
        }
        return (0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0) + 0.05) / 0.05
    }

    fun recent(colors: List<String>): List<String> = colors.mapNotNull(::hex).distinct().take(8)
}
