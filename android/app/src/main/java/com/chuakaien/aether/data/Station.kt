package com.chuakaien.aether.data

import kotlinx.serialization.Serializable
import java.net.URI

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
    val homepage: String? = null,
    val logo: String? = null,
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

enum class SourceKind { DIRECT, BROADCAST, IHEART, RELAY, WEB }

data class SourceMeta(
    val kind: SourceKind,
    val label: String,
    val host: String,
)

object StationSource {
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val FALLBACK_HOST_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://(?:[^@/]+@)?(\\[[^\\]]+]|[^/:?#]+)")

    private val MULTI_PART_TLDS = setOf(
        "co.uk",
        "org.uk",
        "gov.uk",
        "com.au",
        "net.au",
        "org.au",
        "com.sg",
        "com.my",
        "com.hk",
        "com.tw",
        "co.jp",
        "or.jp",
        "co.kr",
        "co.nz",
        "com.cn",
    )

    private val IHEART_HOSTS = listOf(
        "ihrhls.com",
        "iheart.com",
        "ais-arn.streamguys1.com",
    )

    private val BROADCAST_HOSTS = listOf(
        "streamtheworld.com",
        "streamguys1.com",
        "revma.com",
        "ajmide.com",
        "abc-cdn.net.au",
        "bbcmedia.co.uk",
        "nhkworld.jp",
        "cri.cn",
        "cbs.co.kr",
        "ytn.co.kr",
        "franceinter.fr",
        "nrjaudio.fm",
        "axr.online",
        "ifeng.com",
        "hndt.com",
        "cdn77.org",
        "musicradio.com",
        "global.com",
        "bauermedia.co.uk",
        "mediaworks.nz",
        "radiofrance.fr",
        "akamaized.net",
        "fastly.net",
        "bbci.co.uk",
        "bbc.co.uk",
        "abc.net.au",
        "npr.org",
        "rthk.hk",
        "nhk.or.jp",
        "qingting.fm",
        "smg.cn",
        "mediacorp.sg",
        "astro.com.my",
        "audacy.com",
        "swr.de",
        "kexp.org",
        "kcrw.com",
        "somafm.com",
        "radioparadise.com",
    )

    private val RELAY_HOSTS = listOf(
        "zeno.fm",
        "zenoradio.com",
        "myradiostream.com",
        "radioking.com",
        "radiojar.com",
        "laut.fm",
        "rcast.net",
        "shoutcast.com",
        "streema.com",
        "listen2myradio.com",
        "caster.fm",
        "radio.co",
        "voscast.com",
        "streamerr.co",
        "fastcast4u.com",
        "mixlr.com",
        "radioca.st",
        "streamafrica.net",
        "radioboss.fm",
        "airtime.pro",
        "dribbcast.com",
    )

    private fun extractHost(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { URI(trimmed).host }.getOrNull()
        val rawHost = parsed?.takeIf { it.isNotBlank() }
            ?: FALLBACK_HOST_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
            ?: return ""
        return rawHost.lowercase().removePrefix("www.")
    }

    private fun rootDomain(host: String): String {
        if (host.isEmpty()) return ""
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return host
        val last2 = parts.takeLast(2).joinToString(".")
        return if (last2 in MULTI_PART_TLDS && parts.size >= 3) {
            parts.takeLast(3).joinToString(".")
        } else {
            last2
        }
    }

    private fun matchesAny(host: String, list: List<String>): Boolean =
        list.any { entry -> host == entry || host.endsWith(".$entry") }

    private fun isIpHost(host: String): Boolean =
        IPV4_REGEX.matches(host) || host.contains(':')

    fun parse(url: String, homepage: String? = null): SourceMeta {
        val host = extractHost(url)
        if (host.isEmpty()) {
            return SourceMeta(SourceKind.WEB, "", "stream")
        }
        val homeHost = extractHost(homepage)
        val hostRoot = rootDomain(host)
        val homeRoot = rootDomain(homeHost)

        return when {
            matchesAny(host, IHEART_HOSTS) -> SourceMeta(SourceKind.IHEART, "iHeart", host)
            homeRoot.isNotEmpty() && hostRoot == homeRoot && !isIpHost(host) ->
                SourceMeta(SourceKind.DIRECT, "Direct", host)
            isIpHost(host) || matchesAny(host, RELAY_HOSTS) ->
                SourceMeta(SourceKind.RELAY, "Relay", host)
            matchesAny(host, BROADCAST_HOSTS) ->
                SourceMeta(SourceKind.BROADCAST, "Broadcast", host)
            else -> SourceMeta(SourceKind.WEB, "", host)
        }
    }
}
