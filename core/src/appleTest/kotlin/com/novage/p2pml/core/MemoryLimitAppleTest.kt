package com.novage.p2pml.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

class MemoryLimitAppleTest {
    @Test
    fun aCoreHasTheLimitOfTheDevicesMemory() {
        val limit = Core().use { runBlocking { it.getConfig() }.segmentMemoryStorageLimit }
        assertEquals(assertNotNull(defaultMemoryLimit()), limit)
    }
}
