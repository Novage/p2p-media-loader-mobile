package com.novage.p2pml.media3

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HEADER_BYTES = 44
private const val FORMAT_BYTES = 16
private const val PCM: Short = 1
private const val CHANNELS: Short = 1
private const val SAMPLE_RATE = 8_000
private const val SAMPLE_BYTES: Short = 2

// A WAV file with one second of silence: a file that Media3 plays with no decoder.
internal fun silentWav(): ByteArray {
    val dataBytes = SAMPLE_RATE * SAMPLE_BYTES
    return ByteBuffer.allocate(HEADER_BYTES + dataBytes)
        .order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray())
        // The bytes after this field.
        .putInt(HEADER_BYTES - 2 * Int.SIZE_BYTES + dataBytes)
        .put("WAVEfmt ".toByteArray())
        .putInt(FORMAT_BYTES)
        .putShort(PCM)
        .putShort(CHANNELS)
        .putInt(SAMPLE_RATE)
        .putInt(SAMPLE_RATE * SAMPLE_BYTES)
        .putShort(SAMPLE_BYTES)
        .putShort((SAMPLE_BYTES * Byte.SIZE_BITS).toShort())
        .put("data".toByteArray())
        .putInt(dataBytes)
        .array()
}
