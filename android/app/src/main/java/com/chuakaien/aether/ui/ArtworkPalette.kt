package com.chuakaien.aether.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import com.chuakaien.aether.data.Station
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class TrackHeadline(
    val primary: String,
    val secondary: String,
)

object NowPlayingFormatter {
    private val SEPARATORS = listOf(" - ", " — ", " – ")

    /**
     * Splits live radio metadata ("Artist - Song") into clean typography lines:
     * primary = Song Title, secondary = "Artist · Station Name".
     * Falls back cleanly to Station Name + "Location · Genre" when no track is broadcast.
     */
    fun format(nowPlaying: String?, station: Station?): TrackHeadline {
        val raw = nowPlaying?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            for (sep in SEPARATORS) {
                val idx = raw.indexOf(sep)
                if (idx > 0 && idx + sep.length < raw.length) {
                    val artist = raw.substring(0, idx).trim()
                    val title = raw.substring(idx + sep.length).trim()
                    if (artist.isNotEmpty() && title.isNotEmpty()) {
                        val sub = if (station != null) "$artist · ${station.name}" else artist
                        return TrackHeadline(primary = title, secondary = sub)
                    }
                }
            }
            val sub = station?.let { "${it.name} · ${it.location}" }.orEmpty()
            return TrackHeadline(primary = raw, secondary = sub)
        }

        if (station != null) {
            return TrackHeadline(
                primary = station.name,
                secondary = "${station.location} · ${station.genre}",
            )
        }

        return TrackHeadline(
            primary = "Pick a Station",
            secondary = "Choose a station to start streaming",
        )
    }
}

object ArtworkPalette {
    /**
     * Fast zero-dependency dominant accent extractor for dark ambient backdrops.
     * Samples a 12x12 grid from the in-memory artwork bitmap, favors rich non-neutral
     * hues, and clamps saturation/value into a deep night-safe cabin tint.
     */
    fun extractAmbientColor(bitmap: Bitmap?, fallback: Color): Color {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return fallback
        }

        val grid = 12
        val stepX = max(1, bitmap.width / grid)
        val stepY = max(1, bitmap.height / grid)

        // Bucket hues into 18 bins (20 deg each) weighted by saturation & mid-range brightness
        val binWeight = FloatArray(18)
        val binHueX = FloatArray(18)
        val binHueY = FloatArray(18)
        val binSat = FloatArray(18)
        var totalWeight = 0f

        for (y in stepY / 2 until bitmap.height step stepY) {
            for (x in stepX / 2 until bitmap.width step stepX) {
                val pixel = bitmap.getPixel(x, y)
                if (((pixel ushr 24) and 0xFF) < 128) continue
                val r = ((pixel shr 16) and 0xFF) / 255f
                val g = ((pixel shr 8) and 0xFF) / 255f
                val b = (pixel and 0xFF) / 255f

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val delta = maxC - minC

                // Ignore very dark, very washed-out, or near-gray pixels
                if (maxC < 0.14f || delta < 0.08f) continue
                val sat = delta / maxC
                if (sat < 0.18f) continue
                if (maxC > 0.94f && sat < 0.25f) continue

                val hueDeg = when {
                    delta == 0f -> 0f
                    maxC == r -> 60f * (((g - b) / delta) % 6f)
                    maxC == g -> 60f * (((b - r) / delta) + 2f)
                    else -> 60f * (((r - g) / delta) + 4f)
                }.let { if (it < 0f) it + 360f else it }

                // Prefer rich mid-brightness colors over dark mud or blown highlights
                val brightnessScore = 1f - abs(maxC - 0.55f)
                val weight = sat * sat * brightnessScore.coerceAtLeast(0.2f)
                val bin = ((hueDeg / 20f).toInt()).coerceIn(0, 17)
                val rad = Math.toRadians(hueDeg.toDouble())
                binWeight[bin] += weight
                binHueX[bin] += (kotlin.math.cos(rad) * weight).toFloat()
                binHueY[bin] += (kotlin.math.sin(rad) * weight).toFloat()
                binSat[bin] += sat * weight
                totalWeight += weight
            }
        }

        if (totalWeight <= 0.05f) {
            return fallback
        }

        var bestBin = 0
        for (i in 1 until binWeight.size) {
            if (binWeight[i] > binWeight[bestBin]) bestBin = i
        }
        val w = binWeight[bestBin]
        if (w <= 0f) return fallback

        val avgHueRad = kotlin.math.atan2(binHueY[bestBin].toDouble(), binHueX[bestBin].toDouble())
        val avgHue = ((Math.toDegrees(avgHueRad).toFloat()) + 360f) % 360f
        val avgSat = (binSat[bestBin] / w).coerceIn(0.36f, 0.62f)
        // Deep, calm night-safe value so white headlines & icons stay >7:1 contrast
        val darkValue = 0.24f

        return hsvToColor(avgHue, avgSat, darkValue)
    }

    private fun hsvToColor(h: Float, s: Float, v: Float): Color {
        val c = v * s
        val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }
}

enum class ArtworkFrameStyle {
    /** Full-bleed sharp square (track album art or opaque square station logo). */
    FULL_BLEED_SQUARE,
    /** Rounded app icon baked onto opaque white corners: clip with squircle radius to slice off white triangles. */
    SQUIRCLE_CLIP,
    /** Transparent-corner station logo: float borderless directly over the ambient canvas. */
    TRANSPARENT_FLOAT,
    /** Non-square opaque banner logo: neatly fitted inside a subtle tile so nothing clips. */
    FITTED_BANNER,
}

object ArtworkFraming {
    fun classify(bitmap: Bitmap?, isStationLogo: Boolean): ArtworkFrameStyle {
        if (!isStationLogo || bitmap == null || bitmap.isRecycled || bitmap.width < 4 || bitmap.height < 4) {
            return ArtworkFrameStyle.FULL_BLEED_SQUARE
        }
        val w = bitmap.width
        val h = bitmap.height
        val corners = intArrayOf(
            bitmap.getPixel(1, 1),
            bitmap.getPixel(w - 2, 1),
            bitmap.getPixel(1, h - 2),
            bitmap.getPixel(w - 2, h - 2),
        )
        val edgeMidpoints = intArrayOf(
            bitmap.getPixel(w / 2, 2.coerceAtMost(h - 1)),
            bitmap.getPixel(w / 2, (h - 3).coerceAtLeast(0)),
            bitmap.getPixel(2.coerceAtMost(w - 1), h / 2),
            bitmap.getPixel((w - 3).coerceAtLeast(0), h / 2),
        )
        return classifyFromSamples(w, h, corners, edgeMidpoints, isStationLogo = true)
    }

    internal fun classifyFromSamples(
        width: Int,
        height: Int,
        corners: IntArray,
        edgeMidpoints: IntArray,
        isStationLogo: Boolean,
    ): ArtworkFrameStyle {
        if (!isStationLogo || width <= 0 || height <= 0) {
            return ArtworkFrameStyle.FULL_BLEED_SQUARE
        }
        if (corners.count { ((it ushr 24) and 0xFF) < 200 } >= 2) {
            return ArtworkFrameStyle.TRANSPARENT_FLOAT
        }
        val ratio = max(
            width.toFloat() / height.toFloat(),
            height.toFloat() / width.toFloat(),
        )
        if (ratio > 1.15f) {
            return ArtworkFrameStyle.FITTED_BANNER
        }
        val whiteCorners = corners.count { isOpaqueNearWhite(it) }
        val whiteEdges = edgeMidpoints.count { isOpaqueNearWhite(it) }
        if (whiteCorners >= 3 && whiteEdges <= 1) {
            return ArtworkFrameStyle.SQUIRCLE_CLIP
        }
        return ArtworkFrameStyle.FULL_BLEED_SQUARE
    }

    private fun isOpaqueNearWhite(argb: Int): Boolean {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return a >= 200 && r >= 235 && g >= 235 && b >= 235
    }
}
