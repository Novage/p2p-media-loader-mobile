package com.novage.p2pml.testing

import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.io.writeIntLe
import kotlinx.io.writeShortLe

private val HEADER = byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 0x7f)
private const val BLOCK_BYTES = 0xffff
private const val CRC_POLYNOMIAL = 0xEDB88320.toInt()

/** [bytes] in the gzip format, in blocks that are not compressed. */
fun gzip(bytes: ByteArray): ByteArray {
    val packed = Buffer()
    packed.write(HEADER)
    for (start in 0..bytes.size step BLOCK_BYTES) {
        val size = minOf(BLOCK_BYTES, bytes.size - start)
        packed.writeByte(if (start + BLOCK_BYTES > bytes.size) 1 else 0)
        packed.writeShortLe(size.toShort())
        packed.writeShortLe(size.inv().toShort())
        packed.write(bytes, start, start + size)
    }
    packed.writeIntLe(crc32(bytes))
    packed.writeIntLe(bytes.size)
    return packed.readByteArray()
}

private fun crc32(bytes: ByteArray): Int {
    var crc = -1
    for (byte in bytes) {
        crc = crc xor byte.toUByte().toInt()
        repeat(Byte.SIZE_BITS) {
            crc = (crc ushr 1) xor (if (crc and 1 == 1) CRC_POLYNOMIAL else 0)
        }
    }
    return crc.inv()
}
