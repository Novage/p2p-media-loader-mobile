package com.novage.p2pml.core

import kotlin.test.Test
import kotlin.test.assertEquals

// A device's own number is in the tests of each platform.
class MemoryLimitTest {
    @Test
    fun theLimitIsATenthOfTheMemory() {
        assertEquals(204.0, defaultMemoryLimit(2 * GIB))
        // More than an Int holds.
        assertEquals(819.0, defaultMemoryLimit(8 * GIB))
    }

    @Test
    fun theLimitIsNotMoreThanTheCoresForAPhone() {
        assertEquals(1024.0, defaultMemoryLimit(64 * GIB))
    }

    @Test
    fun aMemoryThatIsNotKnownGivesNoLimit() {
        assertEquals(null, defaultMemoryLimit(0))
        // A failed sysconf gives -1.
        assertEquals(null, defaultMemoryLimit(-1))
    }

    private companion object {
        const val GIB = 1024L * 1024 * 1024
    }
}
