// SPDX-License-Identifier: MIT
package de.faserf.tokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfEcosystemLookTest {
    @Test
    fun `fromWire resolves all 4 looks and aliases`() {
        assertEquals(FaserfEcosystemLook.LIQUID_GLASS, FaserfEcosystemLook.fromWire("liquid_glass"))
        assertEquals(FaserfEcosystemLook.LIQUID_GLASS, FaserfEcosystemLook.fromWire("glass"))
        assertEquals(FaserfEcosystemLook.IMMERSIVE_MESH, FaserfEcosystemLook.fromWire("immersive-mesh"))
        assertEquals(FaserfEcosystemLook.OLED_BLACKOUT, FaserfEcosystemLook.fromWire("oled"))
        assertEquals(FaserfEcosystemLook.CLASSIC_EXPRESSIVE, FaserfEcosystemLook.fromWire("classic_expressive"))
        assertEquals(FaserfEcosystemLook.LIQUID_GLASS, FaserfEcosystemLook.fromWire("standard"))
        assertEquals(FaserfEcosystemLook.IMMERSIVE_MESH, FaserfEcosystemLook.fromWire("tinted"))
        assertEquals(FaserfEcosystemLook.OLED_BLACKOUT, FaserfEcosystemLook.fromWire("pure_black_oled"))
        assertEquals(FaserfEcosystemLook.LIQUID_GLASS, FaserfEcosystemLook.fromWire("unknown"))
        assertEquals("Standard", FaserfEcosystemLook.LIQUID_GLASS.displayName)
        assertEquals("Tinted", FaserfEcosystemLook.IMMERSIVE_MESH.displayName)
        assertEquals("Pure Black (OLED)", FaserfEcosystemLook.OLED_BLACKOUT.displayName)
        assertEquals("Solid", FaserfEcosystemLook.CLASSIC_EXPRESSIVE.displayName)
        assertTrue(FaserfEcosystemLook.OLED_BLACKOUT.isOledPure)
        assertFalse(FaserfEcosystemLook.OLED_BLACKOUT.supportsLiveBlur)
        assertFalse(FaserfEcosystemLook.IMMERSIVE_MESH.usesAmbientMesh)
    }

    @Test
    fun `contrast checker enforces WCAG 4_5 ratio and repairs low contrast`() {
        assertTrue(FaserfContrastChecker.contrastRatio(0xFFFAFAFAL, 0xFF09090BL) > 18.0)
        assertTrue(FaserfContrastChecker.hasAccessibleContrast(0xFFFAFAFAL, 0xFF09090BL))
        assertFalse(FaserfContrastChecker.hasAccessibleContrast(0xFF222222L, 0xFF111111L))
        val repaired = FaserfContrastChecker.ensureContrast(0xFF222222L, 0xFF111111L)
        assertTrue(FaserfContrastChecker.hasAccessibleContrast(repaired, 0xFF111111L))
    }

    @Test
    fun `theme json parser parses multi-scheme document and guarantees accessible contrast`() {
        val json = """
            {
              "look": "immersive_mesh",
              "label": "Midnight Iris",
              "accent": "#864AD2",
              "spatialDepth": "cinema",
              "schemes": {
                "dark": {
                  "background": "#09090B",
                  "surface": "#111114",
                  "text": "#202024",
                  "textMuted": "#A1A1A9",
                  "accent": "#864AD2"
                },
                "light": {
                  "background": "#FAFAFA",
                  "surface": "#FFFFFF",
                  "text": "#09090B",
                  "textMuted": "#52525B"
                },
                "oled": {
                  "background": "#000000",
                  "surface": "#040507"
                }
              }
            }
        """.trimIndent()
        val parsed = FaserfLookThemeParser.parse(json).getOrThrow()
        assertEquals(FaserfEcosystemLook.IMMERSIVE_MESH, parsed.look)
        assertEquals("Midnight Iris", parsed.label)
        assertEquals(SpatialDepthMode.CINEMA, parsed.spatialDepth)
        assertEquals(0xFF000000L, parsed.oled.background)
        assertTrue(FaserfContrastChecker.validateDocument(parsed).isEmpty())
    }

    @Test
    fun `shareable FSL1 code roundtrips cleanly and rejects tampered codes`() {
        val spec = FaserfLookShareSpec(
            look = FaserfEcosystemLook.IMMERSIVE_MESH,
            accentArgb = 0xFF3FAFF3L,
            spatialDepth = SpatialDepthMode.CINEMA,
            label = "Ocean Glow",
        )
        val code = FaserfLookShareCode.encode(spec)
        assertTrue(code.startsWith(FaserfLookShareCode.PREFIX))
        val decoded = FaserfLookShareCode.decode(code).getOrThrow()
        assertEquals(spec, decoded)

        assertTrue(FaserfLookShareCode.decode("INVALID-123").isFailure)
        val tampered = code.dropLast(1) + if (code.last() == 'A') 'B' else 'A'
        assertTrue(FaserfLookShareCode.decode(tampered).isFailure)
    }
}
