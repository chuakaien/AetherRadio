package com.chuakaien.aether.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkFramingTest {

    private val opaqueWhite = 0xFFFFFFFF.toInt()
    private val opaqueDark = 0xFF141911.toInt()
    private val opaquePurple = 0xFF9B4DFF.toInt()
    private val transparent = 0x00000000

    @Test
    fun trackArtworkAlwaysRendersAsFullBleedSquare() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 600,
            height = 600,
            corners = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            edgeMidpoints = intArrayOf(opaqueDark, opaqueDark, opaqueDark, opaqueDark),
            isStationLogo = false,
        )
        assertEquals(ArtworkFrameStyle.FULL_BLEED_SQUARE, style)
    }

    @Test
    fun roundedAppIconOnOpaqueWhiteCornersUsesSquircleClip() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 256,
            height = 256,
            corners = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            edgeMidpoints = intArrayOf(opaqueDark, opaqueDark, opaqueDark, opaqueDark),
            isStationLogo = true,
        )
        assertEquals(ArtworkFrameStyle.SQUIRCLE_CLIP, style)
    }

    @Test
    fun solidWhiteSquareLogoStaysFullBleedSquare() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 500,
            height = 500,
            corners = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            edgeMidpoints = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            isStationLogo = true,
        )
        assertEquals(ArtworkFrameStyle.FULL_BLEED_SQUARE, style)
    }

    @Test
    fun coloredFullBleedSquareLogoStaysFullBleedSquare() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 500,
            height = 500,
            corners = intArrayOf(opaquePurple, opaquePurple, opaquePurple, opaquePurple),
            edgeMidpoints = intArrayOf(opaquePurple, opaquePurple, opaquePurple, opaquePurple),
            isStationLogo = true,
        )
        assertEquals(ArtworkFrameStyle.FULL_BLEED_SQUARE, style)
    }

    @Test
    fun transparentCornerLogoFloatsWithoutBox() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 500,
            height = 500,
            corners = intArrayOf(transparent, transparent, transparent, transparent),
            edgeMidpoints = intArrayOf(transparent, transparent, transparent, transparent),
            isStationLogo = true,
        )
        assertEquals(ArtworkFrameStyle.TRANSPARENT_FLOAT, style)
    }

    @Test
    fun nonSquareOpaqueBannerUsesFittedTile() {
        val style = ArtworkFraming.classifyFromSamples(
            width = 768,
            height = 432,
            corners = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            edgeMidpoints = intArrayOf(opaqueWhite, opaqueWhite, opaqueWhite, opaqueWhite),
            isStationLogo = true,
        )
        assertEquals(ArtworkFrameStyle.FITTED_BANNER, style)
    }
}
