package com.chuakaien.aether.data

import kotlinx.serialization.Serializable

@Serializable
data class Station(
    val id: String,
    val name: String,
    val location: String,
    val country: String,
    val language: String,
    val genre: String,
    val format: String,
    val url: String,
    val custom: Boolean = false,
    val top40: Boolean = false,
) {
    val isTop40: Boolean
        get() = top40 || TOP40_REGEX.containsMatchIn(genre)

    companion object {
        private val TOP40_REGEX = Regex("\\btop\\s*40\\b|\\bchr\\b", RegexOption.IGNORE_CASE)
    }
}

@Serializable
data class StationsFile(
    val stations: List<Station> = emptyList(),
)

enum class StationScope(val key: String, val label: String) {
    FAVORITES("fav", "Favorites"),
    ALL("all", "All"),
    TOP40("top40", "Top 40"),
    SINGAPORE("sg", "Singapore"),
    MALAYSIA("my", "Malaysia"),
    CHINA_HK_TW("cn", "China & HK/TW"),
    JP_KR("jpkr", "JP & KR"),
    WEST("west", "West"),
    DISCOVER("explore", "Discover"),
    ;

    companion object {
        fun fromKey(key: String?): StationScope =
            entries.firstOrNull { it.key == key } ?: FAVORITES
    }
}

enum class QualityTier { HD, HIGH, STD, LOW }

data class FormatMeta(
    val tier: QualityTier,
    val label: String,
    val raw: String,
)

object StationQuality {
    private val BITRATE_REGEX = Regex("(\\d+)\\s*K", RegexOption.IGNORE_CASE)

    fun parse(formatStr: String?): FormatMeta {
        val raw = formatStr?.trim().takeUnless { it.isNullOrEmpty() } ?: "Stream"
        val upper = raw.uppercase()

        if (upper.contains("FLAC") || upper.contains("LOSSLESS")) {
            return FormatMeta(tier = QualityTier.HD, label = "HD", raw = raw)
        }

        val kbps = BITRATE_REGEX.find(upper)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val mult = when {
            upper.contains("AAC+") || upper.contains("AACP") || upper.contains("HE-AAC") -> 2.0
            upper.contains("OPUS") -> 2.1
            upper.contains("AAC") -> 1.35
            upper.contains("MP3") -> 1.0
            else -> 1.0
        }

        val score = if (kbps > 0) kotlin.math.round(kbps * mult).toInt() else 100
        val tier = when {
            score >= 220 -> QualityTier.HD
            score >= 140 -> QualityTier.HIGH
            score >= 85 -> QualityTier.STD
            else -> QualityTier.LOW
        }
        val label = when (tier) {
            QualityTier.HD -> "HD"
            QualityTier.HIGH -> "High"
            QualityTier.STD -> "Std"
            QualityTier.LOW -> "Low"
        }
        return FormatMeta(tier = tier, label = label, raw = raw)
    }
}
