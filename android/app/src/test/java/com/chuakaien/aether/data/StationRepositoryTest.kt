package com.chuakaien.aether.data

import com.chuakaien.aether.ui.NowPlayingFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationRepositoryTest {

    private val sampleStations = listOf(
        Station("yes-933", "YES 933", "Singapore, SG", "SG", "Mandarin", "C-Pop / Hits", "AAC+ 64k", "https://example.com/1", top40 = false),
        Station("kiis-1027", "KIIS 102.7 FM", "Los Angeles, US", "US", "English", "Top 40 / CHR", "AAC 48k", "https://example.com/2", top40 = true),
        Station("kiis-1011", "KIIS 101.1", "Melbourne, AU", "AU", "English", "Top 40 / Hits", "AAC+ 64k", "https://example.com/3", top40 = true),
        Station("sh-101", "Dynamic 101", "Shanghai, CN", "CN", "Mandarin", "C-Pop / Top 40", "HLS AAC", "https://example.com/4", top40 = false),
        Station("my-hitz", "HITZ FM", "Kuala Lumpur, MY", "MY", "English", "Top 40 / CHR", "AAC 64k", "https://example.com/5", top40 = true),
    )

    @Test
    fun filtersScopesCorrectly() {
        val top40 = StationRepository.filterByScope(StationScope.TOP40, sampleStations, emptySet())
        assertEquals(4, top40.size) // 3 top40=true + 1 genre containing "Top 40"

        val sg = StationRepository.filterByScope(StationScope.SINGAPORE, sampleStations, emptySet())
        assertEquals(listOf("yes-933"), sg.map { it.id })

        val west = StationRepository.filterByScope(StationScope.WEST, sampleStations, emptySet())
        assertEquals(listOf("kiis-1027", "kiis-1011"), west.map { it.id })

        val favs = StationRepository.filterByScope(StationScope.FAVORITES, sampleStations, setOf("yes-933", "kiis-1011"))
        assertEquals(listOf("yes-933", "kiis-1011"), favs.map { it.id })
    }

    @Test
    fun normalizesCountriesAndAcronyms() {
        assertEquals("United Kingdom", StationRepository.normalizeCountryName("The United Kingdom Of Great Britain", "GB"))
        assertEquals("United States", StationRepository.normalizeCountryName("The United States Of America", "US"))
        assertEquals("BBC", StationRepository.titleCase("bbc"))
        assertEquals("K-Pop / EDM", StationRepository.titleCase("kpop / edm"))
        assertEquals(QualityTier.HD, StationQuality.parse("AAC 320k").tier)
        assertEquals(QualityTier.HIGH, StationQuality.parse("AAC+ 96k").tier)
        assertEquals(QualityTier.STD, StationQuality.parse("AAC+ 64k").tier)
        assertEquals(QualityTier.LOW, StationQuality.parse("AAC 48k").tier)
        assertEquals(StationScope.FAVORITES, StationScope.entries.first())
    }

    @Test
    fun classifiesDiscoverStationSources() {
        val ihr = StationSource.parse("https://stream.revma.ihrhls.com/zc185", "https://kiisfm.iheart.com")
        assertEquals(SourceKind.IHEART, ihr.kind)
        assertEquals("iHeart", ihr.label)

        val direct = StationSource.parse("https://live.abc.net.au/stream.aac", "https://www.abc.net.au/triplej")
        assertEquals(SourceKind.DIRECT, direct.kind)
        assertEquals("Direct", direct.label)

        val broadcast = StationSource.parse("https://playerservices.streamtheworld.com/api/livestream-redirect/CLASS95AAC.aac", "https://www.melisten.sg")
        assertEquals(SourceKind.BROADCAST, broadcast.kind)
        assertEquals("Broadcast", broadcast.label)

        val relay = StationSource.parse("https://stream.zeno.fm/abc123", "https://example.org")
        assertEquals(SourceKind.RELAY, relay.kind)
        assertEquals("Relay", relay.label)

        val ipRelay = StationSource.parse("http://198.51.100.42:8000/live", "https://198.51.100.42")
        assertEquals(SourceKind.RELAY, ipRelay.kind)

        val web = StationSource.parse("https://ice.customradio.example/live.mp3", "https://other-site.example")
        assertEquals(SourceKind.WEB, web.kind)
        assertEquals("ice.customradio.example", web.host)
    }

    @Test
    fun formatsNowPlayingHeadlinesCleanly() {
        val st = sampleStations[2] // KIIS 101.1, Melbourne, AU, Top 40 / Hits
        val split = NowPlayingFormatter.format("Britney Spears - Everytime", st)
        assertEquals("Everytime", split.primary)
        assertEquals("Britney Spears · KIIS 101.1", split.secondary)

        val emDash = NowPlayingFormatter.format("Eminem — The Real Slim Shady", st)
        assertEquals("The Real Slim Shady", emDash.primary)
        assertEquals("Eminem · KIIS 101.1", emDash.secondary)

        val single = NowPlayingFormatter.format("Morning Show Live", st)
        assertEquals("Morning Show Live", single.primary)
        assertEquals("KIIS 101.1 · Melbourne, AU", single.secondary)

        val stationOnly = NowPlayingFormatter.format(null, st)
        assertEquals("KIIS 101.1", stationOnly.primary)
        assertEquals("Melbourne, AU · Top 40 / Hits", stationOnly.secondary)

        val empty = NowPlayingFormatter.format(null, null)
        assertEquals("Pick a Station", empty.primary)
    }

    @Test
    fun normalizesStreamUrlsAcrossSchemesPortsAndTrackingParams() {
        assertEquals(
            StationRepository.normalizeStreamUrl("http://example.com:80/live/stream"),
            StationRepository.normalizeStreamUrl("https://www.Example.com:443/live/stream/?listenerid=123&awparams=foo"),
        )
        assertEquals(
            "202.39.43.67:1935/live/ra000080/chunklist.m3u8",
            StationRepository.normalizeStreamUrl("http://202.39.43.67:1935/live/RA000080/chunklist.m3u8"),
        )
    }

    @Test
    fun buildsBilingualAutoHealQueries() {
        val queries = StationRepository.buildHealQueries("POP Radio 91.7 (台北流行音樂廣播)")
        assertTrue(queries.contains("POP Radio 91.7"))
        assertTrue(queries.contains("台北流行音樂廣播"))
    }

    @Test
    fun reconcilesStaleCustomStationsOnUpdateAndPreservesFavorites() {
        val staleDiscoverDup = Station(
            id = "rb-old-yes933",
            name = "YES 933 (Old Discover)",
            location = "Singapore, SG",
            country = "SG",
            language = "Mandarin",
            genre = "Pop",
            format = "AAC+ 64k",
            url = "https://www.example.com:443/1/?listenerid=xyz",
            custom = true,
        )
        val staleCuratedOverride = sampleStations[1].copy(name = "Outdated KIIS Copy", custom = true)
        val validCustom = Station(
            id = "custom-my-radio",
            name = "My Indie Station",
            location = "Tokyo, JP",
            country = "JP",
            language = "Japanese",
            genre = "Indie",
            format = "MP3 128k",
            url = "https://stream.myindie.jp/live.mp3",
            custom = true,
        )
        val duplicateCustom = validCustom.copy(id = "custom-my-radio-dup", url = "http://www.stream.myindie.jp:80/live.mp3/")

        val res = StationRepository.reconcileLibrary(
            curated = sampleStations,
            custom = listOf(staleDiscoverDup, staleCuratedOverride, validCustom, duplicateCustom),
            favorites = setOf("rb-old-yes933", "kiis-1027", "custom-my-radio-dup"),
            lastStationId = "rb-old-yes933",
        )

        assertTrue(res.changed)
        assertEquals(listOf("custom-my-radio"), res.customStations.map { it.id })
        assertEquals(setOf("yes-933", "kiis-1027", "custom-my-radio"), res.favorites)
        assertEquals("yes-933", res.lastStationId)

        // Dangling lastStationId is cleared cleanly
        val dangling = StationRepository.reconcileLibrary(
            curated = sampleStations,
            custom = listOf(validCustom),
            favorites = setOf("yes-933"),
            lastStationId = "deleted-station-id",
        )
        assertTrue(dangling.changed)
        assertEquals(null, dangling.lastStationId)
    }
}
