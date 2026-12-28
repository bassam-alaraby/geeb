package dev.geeb.wallet

import androidx.compose.ui.graphics.Color
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.ui.components.CARD_COLOR_PRESETS
import dev.geeb.wallet.ui.components.cardPaletteFor
import dev.geeb.wallet.ui.components.compositeOver
import dev.geeb.wallet.ui.components.contrastRatio
import dev.geeb.wallet.ui.components.formatHexColor
import dev.geeb.wallet.ui.components.hsvToColorArgb
import dev.geeb.wallet.ui.components.normalizeCardColorArgb
import dev.geeb.wallet.ui.components.parseHexColorInput
import dev.geeb.wallet.ui.components.rgbToHsv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardPaletteTest {

    @Test
    fun normalizesAndFormatsOpaqueHexColors() {
        assertEquals(0xFF1B5E3FL, normalizeCardColorArgb(0x001B5E3FL))
        assertEquals(0xFF1B5E3FL, normalizeCardColorArgb(0x801B5E3FL))
        assertEquals("#1B5E3F", formatHexColor(0xFF1B5E3FL))
        assertEquals("#000000", formatHexColor(0x00000000L))
        assertEquals("#FFFFFF", formatHexColor(0xFFFFFFFFL))

        assertEquals(0xFF1B5E3FL, parseHexColorInput("#1B5E3F"))
        assertEquals(0xFF1B5E3FL, parseHexColorInput("1b5e3f"))
        assertEquals(0xFF0A2B4CL, parseHexColorInput("  #0a2b4c  "))

        listOf("", "#", "#123", "#12345", "#1234567", "#FF1B5E3F", "#GGGGGG", "blue").forEach { invalid ->
            assertNull("Expected '$invalid' to be rejected", parseHexColorInput(invalid))
        }
    }

    @Test
    fun presetPaletteIncludesDefaultAndUsesDistinctOpaqueColors() {
        assertTrue("Expected at least 6 presets", CARD_COLOR_PRESETS.size >= 6)
        assertEquals(DEFAULT_CARD_COLOR_ARGB, CARD_COLOR_PRESETS.first().colorArgb)
        assertEquals(
            CARD_COLOR_PRESETS.size,
            CARD_COLOR_PRESETS.map { it.colorArgb }.toSet().size,
        )
        assertEquals(
            CARD_COLOR_PRESETS.size,
            CARD_COLOR_PRESETS.map { it.key }.toSet().size,
        )
        CARD_COLOR_PRESETS.forEach { preset ->
            assertEquals(normalizeCardColorArgb(preset.colorArgb), preset.colorArgb)
            assertTrue(preset.key.isNotBlank())
        }
    }

    @Test
    fun hsvRoundTripsPrimaryNeutralAndPresetColors() {
        val samples = listOf(
            0xFF000000L,
            0xFFFFFFFFL,
            0xFF808080L,
            0xFFFF0000L,
            0xFF00FF00L,
            0xFF0000FFL,
            0xFFFFFF00L,
            0xFF00FFFFL,
            0xFFFF00FFL,
        ) + CARD_COLOR_PRESETS.map { it.colorArgb }

        for (color in samples) {
            val hsv = rgbToHsv(color)
            assertTrue("Hue out of range for ${formatHexColor(color)}: ${hsv.hue}", hsv.hue in 0f..360f)
            assertTrue("Sat out of range for ${formatHexColor(color)}: ${hsv.saturation}", hsv.saturation in 0f..1f)
            assertTrue("Val out of range for ${formatHexColor(color)}: ${hsv.value}", hsv.value in 0f..1f)
            val roundTripped = hsvToColorArgb(hsv.hue, hsv.saturation, hsv.value)
            assertEquals("Round-trip mismatch for ${formatHexColor(color)}", color, roundTripped)
        }
    }

    @Test
    fun maintainsWcagAaContrastAcrossPresetsExtremesMidTonesAndGrid() {
        val minRatio = 4.5f
        val explicitColors = listOf(
            0xFF000000L,
            0xFFFFFFFFL,
            0xFF767676L,
            0xFF757575L,
            0xFF808080L,
            0xFF999999L,
            0xFFAAAAAAL,
            0xFF00FF00L,
            0xFFFFAA00L,
            0xFFFFD600L,
            0xFF55AAFFL,
            0xFFD9534FL,
            0xFF8C8C00L,
            0xFF008B8BL,
            0xFFC77D63L,
            0xFF6B8E23L,
            0x001B5E3FL,
        ) + CARD_COLOR_PRESETS.map { it.colorArgb }

        val gridSteps = listOf(0x00, 0x33, 0x66, 0x76, 0x88, 0xAA, 0xCC, 0xFF)
        val gridColors = buildList {
            for (r in gridSteps) {
                for (g in gridSteps) {
                    for (b in gridSteps) {
                        add(0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong())
                    }
                }
            }
        }

        for (rawColor in (explicitColors + gridColors).distinct()) {
            val palette = cardPaletteFor(rawColor)
            val hex = formatHexColor(rawColor)
            assertNotNull("Expected gradient colors for $hex", palette.gradientColors)
            assertEquals(3, palette.gradientColors.size)

            for (stop in palette.gradientColors) {
                val primaryRatio = contrastRatio(palette.contentColor, stop)
                assertTrue(
                    "Primary contrast $primaryRatio < $minRatio for $hex on stop $stop",
                    primaryRatio >= minRatio,
                )

                val compositedMuted = compositeOver(palette.mutedContentColor, stop)
                val mutedRatio = contrastRatio(compositedMuted, stop)
                assertTrue(
                    "Muted contrast $mutedRatio < $minRatio for $hex on stop $stop",
                    mutedRatio >= minRatio,
                )

                val compositedPill = compositeOver(palette.pillBackground, stop)
                val pillRatio = contrastRatio(palette.contentColor, compositedPill)
                assertTrue(
                    "Pill text contrast $pillRatio < $minRatio for $hex on stop $stop",
                    pillRatio >= minRatio,
                )
            }
        }
    }

    @Test
    fun pillFallbackMaintainsWcagAaContrastAcrossMidToneBoundary() {
        val minRatio = 4.5f
        var sawFallback = false
        for (channel in 0x00..0xFF) {
            val gray = 0xFF000000L or
                (channel.toLong() shl 16) or
                (channel.toLong() shl 8) or
                channel.toLong()
            val palette = cardPaletteFor(gray)
            val preferredPill = if (palette.isDarkCard) {
                Color.White.copy(alpha = 0.16f)
            } else {
                Color.Black.copy(alpha = 0.10f)
            }
            if (palette.pillBackground != preferredPill) {
                sawFallback = true
            }
            for (stop in palette.gradientColors) {
                val compositedPill = compositeOver(palette.pillBackground, stop)
                val pillRatio = contrastRatio(palette.contentColor, compositedPill)
                assertTrue(
                    "Pill contrast $pillRatio < $minRatio for ${formatHexColor(gray)} on stop $stop",
                    pillRatio >= minRatio,
                )
            }
        }
        assertTrue("Expected grayscale sweep to exercise fallback pill selection", sawFallback)
    }

    @Test
    fun selectsDarkInkForMidToneWherePreviousLuminanceThresholdFailed() {
        val midTone = 0xFF66CC66L // luminance ~0.46, previously close to threshold; #70B870 ~0.37
        val clearlyMidTone = 0xFF70B870L
        assertTrue(
            "Expected dark ink on $clearlyMidTone for higher WCAG contrast",
            !cardPaletteFor(clearlyMidTone).isDarkCard,
        )
        assertTrue(
            "Expected white contrast > dark ink contrast on deep green",
            cardPaletteFor(DEFAULT_CARD_COLOR_ARGB).isDarkCard,
        )
        assertTrue(
            "Expected dark ink on soft light color",
            !cardPaletteFor(midTone).isDarkCard,
        )
        assertEquals(Color.Black, Color(0xFF000000L))
    }
}
