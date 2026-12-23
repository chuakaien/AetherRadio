package com.chuakaien.aether.data

import android.content.Context
import android.content.SharedPreferences
import com.chuakaien.aether.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class AppSettings(
    val autoResumeOnOpen: Boolean = true,
    val autoVolumeLeveler: Boolean = true,
    val keepScreenOn: Boolean = true,
    val autoOverlayOnLeave: Boolean = false,
    val lastStationId: String? = null,
    val lastScope: StationScope = StationScope.FAVORITES,
)

@Serializable
private data class RbStation(
    val stationuuid: String = "",
    val name: String = "",
    val url_resolved: String? = null,
    val url: String = "",
    val homepage: String? = null,
    val favicon: String? = null,
    val countrycode: String? = null,
    val country: String? = null,
    val state: String? = null,
    val language: String? = null,
    val tags: String? = null,
    val codec: String? = null,
    val bitrate: Int? = null,
)

class StationRepository private constructor(private val appContext: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _stations = MutableStateFlow<List<Station>>(emptyList())
    val stations: StateFlow<List<Station>> = _stations.asStateFlow()

    private val _favorites = MutableStateFlow<Set<String>>(emptySet())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        runPostUpdateCleanupIfNeeded()
        reloadAll()
    }

    private fun runPostUpdateCleanupIfNeeded() {
        val currentVersionCode = BuildConfig.VERSION_CODE
        val lastVersionCode = prefs.getInt(KEY_LAST_APP_VERSION_CODE, 0)
        if (lastVersionCode == currentVersionCode) return

        // 1. Remove leftover downloaded update APKs & temp files in cacheDir
        runCatching {
            File(appContext.cacheDir, "updates").deleteRecursively()
            appContext.cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".apk", ignoreCase = true) || f.name.endsWith(".tmp", ignoreCase = true))) {
                    f.delete()
                }
            }
        }

        // 2. Reconcile stale custom_stations.json against freshly bundled curated stations
        val curated = loadBundledStations()
        val custom = loadCustomStations()
        val favs = loadFavorites()
        val lastStationId = prefs.getString(KEY_LAST_STATION_ID, null)
        val reconciled = reconcileLibrary(curated, custom, favs, lastStationId)
        if (reconciled.changed) {
            saveCustomStations(reconciled.customStations)
            saveFavorites(reconciled.favorites)
            prefs.edit()
                .putString(KEY_LAST_STATION_ID, reconciled.lastStationId)
                .apply()
        }

        prefs.edit()
            .putInt(KEY_LAST_APP_VERSION_CODE, currentVersionCode)
            .apply()
    }

    fun reloadAll() {
        val curated = loadBundledStations()
        val custom = loadCustomStations()
        val curatedIds = curated.mapTo(HashSet()) { it.id }
        val curatedUrls = curated.mapNotNullTo(HashSet()) { normalizeStreamUrl(it.url).ifEmpty { null } }
        val merged = curated.toMutableList()
        val seenIds = curatedIds.toMutableSet()
        for (c in custom) {
            val flagged = c.copy(custom = true)
            val normUrl = normalizeStreamUrl(flagged.url)
            if (flagged.id in seenIds || (normUrl.isNotEmpty() && normUrl in curatedUrls)) {
                continue
            }
            seenIds.add(flagged.id)
            merged.add(flagged)
        }
        _stations.value = merged
        _favorites.value = loadFavorites()
        _settings.value = loadSettings()
    }

    fun findStationById(id: String): Station? =
        _stations.value.firstOrNull { it.id == id }

    fun findMatchingLibraryStation(station: Station): Station? {
        findStationById(station.id)?.let { return it }
        val key = normalizeStreamUrl(station.url)
        if (key.isEmpty()) return null
        return _stations.value.firstOrNull { normalizeStreamUrl(it.url) == key }
    }

    fun stationsForScope(
        scope: StationScope,
        exploreStations: List<Station> = emptyList(),
    ): List<Station> = filterByScope(scope, _stations.value, _favorites.value, exploreStations)

    fun toggleFavorite(stationId: String): Boolean {
        val next = _favorites.value.toMutableSet()
        val added = if (next.contains(stationId)) {
            next.remove(stationId)
            false
        } else {
            next.add(stationId)
            true
        }
        _favorites.value = next
        saveFavorites(next)
        return added
    }

    fun addCustomStation(
        name: String,
        url: String,
        location: String,
        country: String,
        language: String,
        genre: String,
        format: String,
    ): Station {
        val cleanUrl = url.trim()
        val slug = name.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "custom" }
        val station = Station(
            id = "custom-$slug-${System.currentTimeMillis() % 100000}",
            name = name.trim(),
            location = location.trim().ifEmpty { "Custom" },
            country = country.trim().uppercase().ifEmpty { "SG" },
            language = language.trim().ifEmpty { "English" },
            genre = genre.trim().ifEmpty { "Radio" },
            format = format.trim().ifEmpty { "Stream" },
            url = cleanUrl,
            custom = true,
            top40 = false,
        )
        val current = loadCustomStations().toMutableList()
        current.add(station)
        saveCustomStations(current)
        reloadAll()
        return station
    }

    fun deleteCustomStation(stationId: String) {
        val current = loadCustomStations().filterNot { it.id == stationId }
        saveCustomStations(current)
        if (_favorites.value.contains(stationId)) {
            toggleFavorite(stationId)
        }
        reloadAll()
    }

    fun saveDiscoverStationToLibrary(station: Station) {
        if (findMatchingLibraryStation(station) != null) return
        val current = loadCustomStations().toMutableList()
        current.add(station.copy(custom = true))
        saveCustomStations(current)
        reloadAll()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putBoolean(KEY_AUTO_RESUME, next.autoResumeOnOpen)
            .putBoolean(KEY_AUTO_VOLUME_LEVELER, next.autoVolumeLeveler)
            .putBoolean(KEY_KEEP_SCREEN_ON, next.keepScreenOn)
            .putBoolean(KEY_AUTO_OVERLAY_ON_LEAVE, next.autoOverlayOnLeave)
            .putString(KEY_LAST_STATION_ID, next.lastStationId)
            .putString(KEY_LAST_SCOPE, next.lastScope.key)
            .apply()
    }

    fun getOverlayPosition(defaultX: Int, defaultY: Int): Pair<Int, Int> {
        val x = prefs.getInt(KEY_OVERLAY_X, defaultX)
        val y = prefs.getInt(KEY_OVERLAY_Y, defaultY)
        return x to y
    }

    fun saveOverlayPosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_OVERLAY_X, x)
            .putInt(KEY_OVERLAY_Y, y)
            .apply()
    }

    fun getOverlayCollapsed(): Boolean = prefs.getBoolean(KEY_OVERLAY_COLLAPSED, false)

    fun saveOverlayCollapsed(collapsed: Boolean) {
        prefs.edit().putBoolean(KEY_OVERLAY_COLLAPSED, collapsed).apply()
    }

    fun recordLastPlayed(stationId: String) {
        updateSettings { it.copy(lastStationId = stationId) }
    }

    suspend fun searchRadioBrowser(
        query: String?,
        countryCode: String?,
    ): Result<List<Station>> = withContext(Dispatchers.IO) {
        runCatching {
            val urlBuilder = "https://de1.api.radio-browser.info/json/stations/search"
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("hidebroken", "true")
                .addQueryParameter("order", "clickcount")
                .addQueryParameter("reverse", "true")
                .addQueryParameter("limit", "40")

            query?.trim()?.takeIf { it.isNotEmpty() }?.let {
                urlBuilder.addQueryParameter("name", it)
            }
            countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "ALL" }?.let {
                urlBuilder.addQueryParameter("countrycode", it)
            }

            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Radio Browser HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val rows = json.decodeFromString<List<RbStation>>(body)
                rows.mapNotNull { mapRadioBrowserStation(it) }
            }
        }
    }

    /**
     * Queries Radio Browser for a fresh live replacement stream URL when a station's
     * current URL fails repeatedly. Filters out the failing URL (normalized) and picks
     * the top working match for the same country & station name.
     */
    suspend fun findReplacementStreamUrl(station: Station): String? = withContext(Dispatchers.IO) {
        val badKey = normalizeStreamUrl(station.url)
        val queries = buildHealQueries(station.name)
        val cc = station.country.trim().uppercase().takeIf { it.length == 2 && it != "GL" }

        fun isStreamReachable(url: String): Boolean {
            return runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }.getOrDefault(false)
        }

        for (q in queries) {
            val res = searchRadioBrowser(query = q, countryCode = cc).getOrNull().orEmpty()
            for (cand in res.take(4)) {
                val ck = normalizeStreamUrl(cand.url)
                if (ck.isNotEmpty() && ck != badKey && isStreamReachable(cand.url)) {
                    return@withContext cand.url
                }
            }
        }
        if (cc != null) {
            for (q in queries) {
                val res = searchRadioBrowser(query = q, countryCode = null).getOrNull().orEmpty()
                for (cand in res.take(3)) {
                    val ck = normalizeStreamUrl(cand.url)
                    if (ck.isNotEmpty() && ck != badKey && isStreamReachable(cand.url)) {
                        return@withContext cand.url
                    }
                }
            }
        }
        null
    }

    private fun loadBundledStations(): List<Station> {
        return runCatching {
            appContext.assets.open("stations.json").bufferedReader().use { reader ->
                json.decodeFromString<StationsFile>(reader.readText()).stations
            }
        }.getOrDefault(emptyList())
    }

    private fun customStationsFile(): File = File(appContext.filesDir, "custom_stations.json")

    private fun loadCustomStations(): List<Station> {
        val file = customStationsFile()
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<Station>>(file.readText())
        }.getOrDefault(emptyList())
    }

    private fun saveCustomStations(list: List<Station>) {
        runCatching {
            customStationsFile().writeText(json.encodeToString(list))
        }
    }

    private fun favoritesFile(): File = File(appContext.filesDir, "favorites.json")

    private fun loadFavorites(): Set<String> {
        val file = favoritesFile()
        if (!file.exists()) return DEFAULT_FAVORITES
        return runCatching {
            json.decodeFromString<List<String>>(file.readText()).toSet()
        }.getOrDefault(DEFAULT_FAVORITES)
    }

    private fun saveFavorites(favs: Set<String>) {
        runCatching {
            favoritesFile().writeText(json.encodeToString(favs.toList()))
        }
    }

    private fun loadSettings(): AppSettings {
        return AppSettings(
            autoResumeOnOpen = prefs.getBoolean(KEY_AUTO_RESUME, true),
            autoVolumeLeveler = prefs.getBoolean(KEY_AUTO_VOLUME_LEVELER, true),
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true),
            autoOverlayOnLeave = prefs.getBoolean(KEY_AUTO_OVERLAY_ON_LEAVE, false),
            lastStationId = prefs.getString(KEY_LAST_STATION_ID, null),
            lastScope = StationScope.fromKey(prefs.getString(KEY_LAST_SCOPE, StationScope.FAVORITES.key)),
        )
    }

    companion object {
        val USER_AGENT: String = "Pureband/${BuildConfig.VERSION_NAME} (Android Car)"
        private const val PREFS_NAME = "aether_prefs"
        private const val KEY_AUTO_RESUME = "auto_resume_on_open"
        private const val KEY_AUTO_VOLUME_LEVELER = "auto_volume_leveler"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_AUTO_OVERLAY_ON_LEAVE = "auto_overlay_on_leave"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val KEY_OVERLAY_COLLAPSED = "overlay_collapsed"
        private const val KEY_LAST_STATION_ID = "last_station_id"
        private const val KEY_LAST_SCOPE = "last_scope"
        private const val KEY_LAST_APP_VERSION_CODE = "last_app_version_code"

        private val ASIA_COUNTRIES = setOf("SG", "MY", "CN", "HK", "TW", "JP", "KR")
        private val EXCLUDED_LANGUAGES = listOf("hindi", "tamil", "punjabi", "telugu", "malayalam", "indian")
        private val VOLATILE_QUERY_KEYS = setOf(
            "listenerid",
            "awparams",
            "dist",
            "source",
            "src",
            "utm_source",
            "utm_medium",
            "utm_campaign",
            "_",
        )

        fun normalizeStreamUrl(rawUrl: String?): String {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return ""
            return runCatching {
                val uri = java.net.URI(trimmed)
                val host = (uri.host ?: "").lowercase().removePrefix("www.")
                if (host.isEmpty()) return@runCatching trimmed.lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
                val scheme = (uri.scheme ?: "").lowercase()
                val port = when {
                    uri.port <= 0 -> ""
                    scheme == "http" && uri.port == 80 -> ""
                    scheme == "https" && uri.port == 443 -> ""
                    else -> ":${uri.port}"
                }
                val path = (uri.rawPath ?: "").trimEnd('/').lowercase()
                val keptParams = (uri.rawQuery ?: "")
                    .split('&')
                    .filter { it.isNotBlank() }
                    .mapNotNull { pair ->
                        val eq = pair.indexOf('=')
                        val k = (if (eq >= 0) pair.substring(0, eq) else pair).lowercase()
                        val v = if (eq >= 0) pair.substring(eq + 1) else ""
                        if (k in VOLATILE_QUERY_KEYS || k.startsWith("aw_0_1st.")) null else "$k=$v"
                    }
                    .sorted()
                val qs = if (keptParams.isNotEmpty()) "?${keptParams.joinToString("&")}" else ""
                "$host$port$path$qs"
            }.getOrElse {
                trimmed.lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
            }
        }

        internal fun buildHealQueries(stationName: String): List<String> {
            val raw = stationName.trim()
            if (raw.isEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            val base = raw.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim()
            if (base.length >= 3) out.add(base)
            Regex("\\(([^)]+)\\)").find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { inner ->
                if (inner.length >= 2) out.add(inner)
            }
            if (raw.length >= 3) out.add(raw)
            val firstToken = base.split(Regex("\\s+")).firstOrNull().orEmpty()
            if (firstToken.length >= 4 && firstToken != base) {
                out.add(firstToken)
            }
            return out.toList()
        }

        data class LibraryReconcileResult(
            val customStations: List<Station>,
            val favorites: Set<String>,
            val lastStationId: String?,
            val changed: Boolean,
        )

        /**
         * Cleans stale saved custom stations after an app update:
         * - Drops any custom entry whose ID or normalized stream URL now matches a curated station,
         *   remapping its Favorite star and last-played ID onto the curated station so nothing is lost.
         * - Deduplicates repeated custom entries by ID or normalized stream URL.
         * - Clears a dangling lastStationId if it no longer exists in the merged catalog.
         */
        fun reconcileLibrary(
            curated: List<Station>,
            custom: List<Station>,
            favorites: Set<String>,
            lastStationId: String?,
        ): LibraryReconcileResult {
            val curatedById = curated.associateBy { it.id }
            val curatedByUrl = LinkedHashMap<String, Station>()
            for (s in curated) {
                val key = normalizeStreamUrl(s.url)
                if (key.isNotEmpty() && key !in curatedByUrl) {
                    curatedByUrl[key] = s
                }
            }

            val keptCustom = ArrayList<Station>(custom.size)
            val keptById = LinkedHashMap<String, Station>()
            val keptByUrl = LinkedHashMap<String, Station>()
            val idRemap = HashMap<String, String>()
            var changed = false

            for (raw in custom) {
                val normUrl = normalizeStreamUrl(raw.url)
                val curatedMatch = curatedById[raw.id]
                    ?: if (normUrl.isNotEmpty()) curatedByUrl[normUrl] else null
                if (curatedMatch != null) {
                    if (raw.id != curatedMatch.id) {
                        idRemap[raw.id] = curatedMatch.id
                    }
                    changed = true
                    continue
                }

                val existingCustom = keptById[raw.id]
                    ?: if (normUrl.isNotEmpty()) keptByUrl[normUrl] else null
                if (existingCustom != null) {
                    if (raw.id != existingCustom.id) {
                        idRemap[raw.id] = existingCustom.id
                    }
                    changed = true
                    continue
                }

                val flagged = raw.copy(custom = true)
                if (!raw.custom) changed = true
                keptCustom.add(flagged)
                keptById[flagged.id] = flagged
                if (normUrl.isNotEmpty()) {
                    keptByUrl[normUrl] = flagged
                }
            }

            val nextFavorites = LinkedHashSet<String>(favorites.size)
            for (favId in favorites) {
                val mapped = idRemap[favId] ?: favId
                if (mapped != favId) changed = true
                nextFavorites.add(mapped)
            }
            if (nextFavorites != favorites) changed = true

            val validIds = curatedById.keys + keptById.keys
            val remappedLast = lastStationId?.let { idRemap[it] ?: it }
            val nextLastStationId = remappedLast?.takeIf { it in validIds }
            if (nextLastStationId != lastStationId) changed = true

            return LibraryReconcileResult(
                customStations = keptCustom,
                favorites = nextFavorites,
                lastStationId = nextLastStationId,
                changed = changed,
            )
        }

        val DEFAULT_FAVORITES = setOf(
            "yes-933",
            "class-95",
            "987",
            "kiis-1011",
            "somafm-groove",
        )

        @Volatile
        private var instance: StationRepository? = null

        fun getInstance(context: Context): StationRepository {
            return instance ?: synchronized(this) {
                instance ?: StationRepository(context.applicationContext).also { instance = it }
            }
        }

        fun filterByScope(
            scope: StationScope,
            allStations: List<Station>,
            favorites: Set<String>,
            exploreStations: List<Station> = emptyList(),
        ): List<Station> = when (scope) {
            StationScope.ALL -> allStations
            StationScope.TOP40 -> allStations.filter { it.isTop40 }
            StationScope.SINGAPORE -> allStations.filter { it.country == "SG" }
            StationScope.MALAYSIA -> allStations.filter { it.country == "MY" }
            StationScope.CHINA_HK_TW -> allStations.filter { it.country in setOf("CN", "HK", "TW") }
            StationScope.JP_KR -> allStations.filter { it.country in setOf("JP", "KR") }
            StationScope.WEST -> allStations.filter { it.country !in ASIA_COUNTRIES }
            StationScope.FAVORITES -> allStations.filter { it.id in favorites }
            StationScope.DISCOVER -> exploreStations
        }

        fun titleCase(s: String): String {
            return s.trim()
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .joinToString(" ") { w ->
                    when (w.lowercase()) {
                        "bbc" -> "BBC"
                        "npr" -> "NPR"
                        "nhk" -> "NHK"
                        "cna" -> "CNA"
                        "cnn" -> "CNN"
                        "abc" -> "ABC"
                        "rthk" -> "RTHK"
                        "icrt" -> "ICRT"
                        "edm" -> "EDM"
                        "r&b", "rnb" -> "R&B"
                        "fm" -> "FM"
                        "am" -> "AM"
                        "dj" -> "DJ"
                        "uk" -> "UK"
                        "us" -> "US"
                        "usa" -> "USA"
                        "ost" -> "OST"
                        "k-pop", "kpop" -> "K-Pop"
                        "j-pop", "jpop" -> "J-Pop"
                        "c-pop", "cpop" -> "C-Pop"
                        else -> w.replaceFirstChar { it.uppercase() }
                    }
                }
        }

        fun normalizeCountryName(raw: String, cc: String): String {
            when (cc.uppercase()) {
                "GB", "UK" -> return "United Kingdom"
                "US" -> return "United States"
                "RU" -> return "Russia"
                "KR" -> return "South Korea"
                "KP" -> return "North Korea"
                "TW" -> return "Taiwan"
                "HK" -> return "Hong Kong"
                "MO" -> return "Macau"
                "AE" -> return "UAE"
                "NL" -> return "Netherlands"
                "PH" -> return "Philippines"
                "CZ" -> return "Czechia"
                "VN" -> return "Vietnam"
                "IR" -> return "Iran"
                "VE" -> return "Venezuela"
                "BO" -> return "Bolivia"
                "TZ" -> return "Tanzania"
            }
            val trimmed = raw.trim()
            return trimmed.removePrefix("The ").removePrefix("the ")
        }

        private fun mapRadioBrowserStation(r: RbStation): Station? {
            val streamUrl = r.url_resolved?.trim()?.takeIf { it.isNotEmpty() }
                ?: r.url.trim()
            if (streamUrl.isEmpty()) return null
            if (!streamUrl.startsWith("http://") && !streamUrl.startsWith("https://")) return null

            val cc = r.countrycode?.trim()?.uppercase().orEmpty()
            if (cc == "IN") return null

            val langLow = r.language?.lowercase().orEmpty()
            if (EXCLUDED_LANGUAGES.any { langLow.contains(it) }) return null

            val state = r.state?.trim().orEmpty()
            val countryName = normalizeCountryName(r.country.orEmpty(), cc)
            val location = when {
                state.isNotEmpty() && state.length <= 28 && cc.isNotEmpty() -> "$state, $cc"
                countryName.isNotEmpty() && cc.isNotEmpty() -> "$countryName, $cc"
                cc.isNotEmpty() -> cc
                else -> "Global"
            }

            val language = r.language.orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(2)
                .joinToString(" / ") { titleCase(it) }
                .ifEmpty { "Unknown" }

            val genre = r.tags.orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(2)
                .joinToString(" / ") { titleCase(it) }
                .ifEmpty { "Radio" }

            val codec = r.codec?.trim().orEmpty().ifEmpty { "STREAM" }
            val br = r.bitrate ?: 0
            val format = when {
                br > 0 -> "$codec ${br}k"
                codec.equals("UNKNOWN", ignoreCase = true) -> "Stream"
                else -> codec
            }

            val rawLogo = r.favicon?.trim().orEmpty()
            val cleanLogo = rawLogo.takeIf { u ->
                (u.startsWith("https://") || u.startsWith("http://")) &&
                    !u.substringBefore('?').endsWith(".svg", ignoreCase = true) &&
                    !u.substringBefore('?').endsWith(".ico", ignoreCase = true)
            }

            return Station(
                id = "rb-${r.stationuuid}",
                name = r.name.trim().ifEmpty { "Radio Station" },
                location = location,
                country = cc.ifEmpty { "GL" },
                language = language,
                genre = genre,
                format = format,
                url = streamUrl,
                homepage = r.homepage?.trim()?.ifEmpty { null },
                logo = cleanLogo,
                custom = false,
                top40 = false,
            )
        }
    }
}
