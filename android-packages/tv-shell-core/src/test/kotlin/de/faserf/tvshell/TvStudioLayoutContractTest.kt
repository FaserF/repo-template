// SPDX-License-Identifier: MIT
package de.faserf.tvshell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvStudioLayoutContractTest {
    @Test
    fun presetRoundTripsThroughJsonAndValidates() {
        for (preset in TvStudioLayout.SUPPORTED_PRESETS) {
            val layout = TvStudioLayout.forPreset(preset, id = "layout-$preset")
            assertTrue("preset $preset should validate", layout.validate().isEmpty())
            val parsed = TvStudioLayout.fromJson(layout.toJson())
            assertEquals(layout, parsed)
        }
    }

    @Test
    fun validatorCatchesDuplicateRowsAndBadColumns() {
        val bad = TvStudioLayout(
            id = "bad",
            preset = "minimal",
            columns = 12,
            rows = listOf(TvStudioRow("r1", "One"), TvStudioRow("r1", "Dup")),
        )
        val errors = bad.validate()
        assertEquals(2, errors.size)
    }
}
