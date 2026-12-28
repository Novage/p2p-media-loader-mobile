package com.novage.p2pml.core

private const val BYTES_PER_MIB = 1024 * 1024
private const val PART_OF_THE_MEMORY = 10
// The JS core's own limit for a phone.
private const val MAX_MIB = 1024L

/**
 * The library's default of [CoreConfig.segmentMemoryStorageLimit], in MiB, on a device with
 * [deviceBytes] of memory: a tenth of it, 1024 at most. Null when the memory is not known (0 or
 * less): the JS core then takes its own default. See specs/engine.md, "The memory for segments".
 */
internal fun defaultMemoryLimit(deviceBytes: Long = deviceMemoryBytes()): Double? =
    if (deviceBytes <= 0) null
    else minOf(deviceBytes / BYTES_PER_MIB / PART_OF_THE_MEMORY, MAX_MIB).toDouble()

/** The memory of the device that the system can use, in bytes. */
internal expect fun deviceMemoryBytes(): Long
