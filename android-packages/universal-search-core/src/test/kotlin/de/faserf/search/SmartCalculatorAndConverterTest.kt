// SPDX-License-Identifier: MIT
package de.faserf.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCalculatorAndConverterTest {
    @Test
    fun evaluatesArithmeticWithGermanDecimalsAndPrecedence() {
        assertEquals("14", SmartCalculatorAndConverter.evaluate("2 + 3 * 4")?.formattedValue)
        assertEquals("25", SmartCalculatorAndConverter.evaluate("12,5 * 2")?.formattedValue)
        assertEquals("8", SmartCalculatorAndConverter.evaluate("2^3")?.formattedValue)
        assertNull(SmartCalculatorAndConverter.evaluate("Fernseher LEDs"))
    }

    @Test
    fun convertsUnitsAndReferenceCurrency() {
        val temp = SmartCalculatorAndConverter.evaluate("100 c in f")
        assertNotNull(temp)
        assertEquals("212 °F", temp?.formattedValue)

        val km = SmartCalculatorAndConverter.evaluate("10 km in mi")
        assertNotNull(km)
        assertTrue(km!!.formattedValue.startsWith("6,21"))

        val usd = SmartCalculatorAndConverter.evaluate("100 usd in eur")
        assertNotNull(usd)
        assertTrue(usd!!.formattedValue.endsWith("EUR"))
    }
}
