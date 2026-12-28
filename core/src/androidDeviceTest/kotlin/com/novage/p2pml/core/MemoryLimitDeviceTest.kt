package com.novage.p2pml.core

import android.app.ActivityManager
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

// The memory that a device tells, which a JVM on a computer cannot give.
class MemoryLimitDeviceTest {
    @Test
    fun aCoreHasTheLimitOfTheDevicesMemory() {
        val memory = ActivityManager.MemoryInfo()
        InstrumentationRegistry.getInstrumentation()
            .context
            .getSystemService(ActivityManager::class.java)
            .getMemoryInfo(memory)
        assertEquals(memory.totalMem, deviceMemoryBytes())
        val limit = Core().use { runBlocking { it.getConfig() }.segmentMemoryStorageLimit }
        Log.i("P2PML", "memory: ${memory.totalMem} bytes, the limit for segments: $limit MiB")
        assertEquals(defaultMemoryLimit(memory.totalMem), limit)
    }
}
