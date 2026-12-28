// SPDX-License-Identifier: MIT
package de.faserf.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesCoreTest {
    @Test
    fun protectAndVerifyPinWithLockout() {
        val base = Profile(id = "adult-1", name = "Alex", child = false)
        val protected = ProfileSecurityCore.protect(base, "1234")
        assertNotEquals("1234", protected.pinHash)
        assertTrue(ProfileSecurityCore.matchesPin(protected, "1234"))
        assertFalse(ProfileSecurityCore.matchesPin(protected, "0000"))

        val store = InMemoryPinLockoutStore()
        var now = 1_000L
        repeat(ProfileSecurityCore.MAX_FAILED_ATTEMPTS) {
            assertFalse(ProfileSecurityCore.verify(protected, "9999", store, now))
            now += 100L
        }
        val locked = runCatching { ProfileSecurityCore.verify(protected, "1234", store, now) }
        assertTrue(locked.isFailure)
        assertTrue(ProfileSecurityCore.verify(protected, "1234", store, now + ProfileSecurityCore.LOCKOUT_DURATION_MS))
    }

    @Test
    fun childPermissionsAndLastAdultGuard() {
        val adult = Profile(id = "p1", name = "Parent", child = false)
        val kid = Profile(id = "k1", name = "Kid", child = true)
        val updated = ProfilePermissionsCore.withChildApp(listOf(adult, kid), "k1", "com.example.game", true)
        assertEquals(listOf("com.example.game"), updated.first { it.id == "k1" }.allowedApps)

        val removed = ProfilePermissionsCore.withoutProfile(updated, "k1", "k1")
        assertEquals(listOf("p1"), removed.first.map { it.id })
        assertEquals("p1", removed.second)

        val lastAdultFail = runCatching { ProfilePermissionsCore.withoutProfile(removed.first, "p1", "p1") }
        assertTrue(lastAdultFail.isFailure)
    }

    @Test
    fun childAllowlistRejectsMoreThan100Apps() {
        val kid = Profile(
            id = "k1",
            name = "Kid",
            child = true,
            allowedApps = (1..100).map { "com.example.app$it" },
        )
        val overflow = runCatching {
            ProfilePermissionsCore.withChildApp(listOf(kid), "k1", "com.example.app101", true)
        }
        assertTrue(overflow.isFailure)
    }
}
