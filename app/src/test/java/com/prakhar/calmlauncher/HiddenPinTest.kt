package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenPinTest {
    @Test fun rightPinVerifies() = assertTrue(HiddenPin.verify(HiddenPin.make("4821"), "4821"))
    @Test fun wrongPinFails() = assertFalse(HiddenPin.verify(HiddenPin.make("4821"), "4822"))
    @Test fun storedValueIsSaltAndHashOnly() {
        val parts = HiddenPin.make("4821").split(":")
        assertEquals(2, parts.size)
        assertEquals(32, parts[0].length) // 16-byte salt, hex
        assertEquals(64, parts[1].length) // 256-bit hash, hex
        assertTrue(parts.all { p -> p.all { it in '0'..'9' || it in 'a'..'f' } })
    }
    @Test fun lockoutGrowsEveryFifthFailure() {
        assertEquals(0L, HiddenPin.lockoutMs(4))
        assertEquals(30_000L, HiddenPin.lockoutMs(5))
        assertEquals(0L, HiddenPin.lockoutMs(6))
        assertEquals(60_000L, HiddenPin.lockoutMs(10))
        assertEquals(300_000L, HiddenPin.lockoutMs(15))
        assertEquals(3_600_000L, HiddenPin.lockoutMs(40))
    }
    @Test fun saltMakesEachHashDifferent() = assertNotEquals(HiddenPin.make("4821"), HiddenPin.make("4821"))
    @Test fun garbageStoredValueFails() {
        assertFalse(HiddenPin.verify(null, "4821"))
        assertFalse(HiddenPin.verify("nonsense", "4821"))
        assertFalse(HiddenPin.verify("zz:abc", "4821"))
    }
    @Test fun validLengthsAndDigitsOnly() {
        assertTrue(HiddenPin.valid("1234")); assertTrue(HiddenPin.valid("12345678"))
        assertFalse(HiddenPin.valid("123")); assertFalse(HiddenPin.valid("123456789")); assertFalse(HiddenPin.valid("12a4"))
    }
}
