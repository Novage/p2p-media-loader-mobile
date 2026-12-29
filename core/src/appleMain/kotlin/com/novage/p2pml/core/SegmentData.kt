@file:OptIn(ExperimentalObjCName::class)

package com.novage.p2pml.core

import kotlin.experimental.ExperimentalObjCName
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

// Swift has these in place of the Kotlin arrays, which it can only read one byte at a time.

/** The bytes of the whole segment. Each read makes a copy, so read it once. */
@ObjCName("data")
public val SegmentResponse.nsData: NSData
    get() = data.toNSData()

/** The bytes of the whole segment. Each read makes a copy, so read it once. */
@ObjCName("data")
public val P2PSegmentContext.nsData: NSData
    get() = data.toNSData()

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData()
    else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
