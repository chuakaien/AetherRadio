package com.chuakaien.aether.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

data class ResolvedArtwork(
    val url: String,
    val bytes: ByteArray,
    val bitmap: Bitmap,
)

@Serializable
private data class ItunesSearchResponse(
    val results: List<ItunesResult> = emptyList(),
)

@Serializable
private data class ItunesResult(
    val artistName: String = "",
    val trackName: String = "",
    val artworkUrl100: String? = null,
)

@Serializable
private data class DeezerSearchResponse(
    val data: List<DeezerResult> = emptyList(),
)

@Serializable
private data class DeezerResult(
    val title: String = "",
    val artist: DeezerArtist? = null,
    val album: DeezerAlbum? = null,
)

@Serializable
private data class DeezerArtist(
    val name: String = "",
)

@Serializable
private data class DeezerAlbum(
    val cover_big: String? = null,
    val cover_medium: String? = null,
)

/**
 * Keyless, RAM-only album art resolver (iTunes Search API with Deezer fallback).
 * Writes zero files to disk; bounded in-memory caches are cleared automatically on exit.
 */
class ArtworkResolver(private val httpClient: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true }

    // Bounded RAM-only caches (zero disk footprint)
    private val urlCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_URL_CACHE
    }
    private val bitmapCache = object : LinkedHashMap<String, ResolvedArtwork>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedArtwork>?): Boolean =
            size > MAX_BITMAP_CACHE
    }

    suspend fun resolve(nowPlaying: String): ResolvedArtwork? = withContext(Dispatchers.IO) {
        val query = normalizeTrackQuery(nowPlaying) ?: return@withContext null
        val cacheKey = query.lowercase()

        val artUrl = synchronized(urlCache) {
            if (urlCache.containsKey(cacheKey)) urlCache[cacheKey] else null
        } ?: run {
            val found = lookupItunes(query) ?: lookupDeezer(query) ?: ""
            synchronized(urlCache) { urlCache[cacheKey] = found }
            found
        }

        if (artUrl.isEmpty()) return@withContext null

        synchronized(bitmapCache) { bitmapCache[artUrl] }?.let { return@withContext it }

        val downloaded = downloadArtwork(artUrl) ?: return@withContext null
        synchronized(bitmapCache) { bitmapCache[artUrl] = downloaded }
        downloaded
    }

    /**
     * Fetches and validates a station logo URL into the same bounded RAM cache.
     * Rejects broken links, SVGs/ICOs, or tiny (<64px) favicons so the UI falls back
     * cleanly to the animated equalizer.
     */
    suspend fun resolveLogo(logoUrl: String?): ResolvedArtwork? = withContext(Dispatchers.IO) {
        val clean = logoUrl?.trim().orEmpty()
        if (clean.isEmpty()) return@withContext null
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) return@withContext null
        val pathNoQuery = clean.substringBefore('?').lowercase()
        if (pathNoQuery.endsWith(".svg") || pathNoQuery.endsWith(".ico")) return@withContext null

        synchronized(bitmapCache) { bitmapCache[clean] }?.let { return@withContext it }

        val downloaded = downloadArtwork(clean, minDimPx = 64) ?: return@withContext null
        synchronized(bitmapCache) { bitmapCache[clean] = downloaded }
        downloaded
    }

    private fun lookupItunes(query: String): String? {
        return try {
            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", query)
                .addQueryParameter("media", "music")
                .addQueryParameter("entity", "song")
                .addQueryParameter("limit", "3")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", StationRepository.USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val parsed = json.decodeFromString<ItunesSearchResponse>(body)
                for (item in parsed.results) {
                    val rawUrl = item.artworkUrl100 ?: continue
                    if (isPlausibleMatch(query, item.artistName, item.trackName)) {
                        return upgradeItunesArtwork(rawUrl)
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun lookupDeezer(query: String): String? {
        return try {
            val url = "https://api.deezer.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", "3")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", StationRepository.USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val parsed = json.decodeFromString<DeezerSearchResponse>(body)
                for (item in parsed.data) {
                    val cover = item.album?.cover_big ?: item.album?.cover_medium ?: continue
                    val artist = item.artist?.name ?: ""
                    if (isPlausibleMatch(query, artist, item.title)) {
                        return cover
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadArtwork(url: String, minDimPx: Int = 1): ResolvedArtwork? {
        val browserUa =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        for (attempt in 0..1) {
            val ua = if (attempt == 0) StationRepository.USER_AGENT else browserUa
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (attempt == 0 && (resp.code == 403 || resp.code >= 500)) {
                            // Retry once with standard browser UA or after transient 5xx
                            return@use
                        }
                        return null
                    }
                    val bytes = resp.body?.bytes() ?: return null
                    if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                    if (bmp.width < minDimPx || bmp.height < minDimPx) return null
                    return ResolvedArtwork(url = url, bytes = bytes, bitmap = bmp)
                }
            } catch (_: Exception) {
                if (attempt == 0) {
                    try {
                        Thread.sleep(450L)
                    } catch (_: InterruptedException) {
                        return null
                    }
                }
            }
        }
        return null
    }

    companion object {
        private const val MAX_URL_CACHE = 64
        private const val MAX_BITMAP_CACHE = 8
        private const val MAX_IMAGE_BYTES = 1_500_000

        private val BRACKET_REGEX = Regex("\\[[^\\]]*\\]")
        private val NOISE_TAGS = listOf(
            "(Radio Edit)",
            "(radio edit)",
            "(Clean)",
            "(clean)",
            "(Explicit)",
            "(explicit)",
            "(Original Mix)",
            "(Remastered)",
        )
        private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}]+")

        fun normalizeTrackQuery(nowPlaying: String): String? {
            val trimmed = nowPlaying.trim()
            if (trimmed.length < 4 || trimmed.contains("http://") || trimmed.contains("https://")) {
                return null
            }
            val hasSep = trimmed.contains(" - ") || trimmed.contains(" – ") || trimmed.contains(" — ")
            val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (!hasSep && words.size < 2) return null

            var cleaned = BRACKET_REGEX.replace(trimmed, "")
            for (tag in NOISE_TAGS) {
                cleaned = cleaned.replace(tag, "")
            }
            val normalized = cleaned
                .replace(" – ", " ")
                .replace(" — ", " ")
                .replace(" - ", " ")
                .trim()
                .replace(Regex("\\s+"), " ")
            return if (normalized.length < 4) null else normalized
        }

        fun upgradeItunesArtwork(url: String): String {
            return url
                .replace("100x100bb", "600x600bb")
                .replace("100x100-75", "600x600-75")
        }

        fun isPlausibleMatch(query: String, candidateArtist: String, candidateTitle: String): Boolean {
            val tokens = NON_ALNUM_REGEX.split(query.lowercase()).filter { it.length >= 2 }
            if (tokens.isEmpty()) return false
            val combined = "$candidateArtist $candidateTitle".lowercase()
            val hits = tokens.count { combined.contains(it) }
            return if (tokens.size <= 2) hits >= 1 else hits >= 2
        }
    }
}
