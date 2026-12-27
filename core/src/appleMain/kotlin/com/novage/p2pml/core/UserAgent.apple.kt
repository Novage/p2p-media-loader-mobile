package com.novage.p2pml.core

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.Foundation.NSProcessInfo

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
internal actual fun systemName(): String {
    // The core keeps fewer segments in memory for "iPhone". On an iPad too: its name needs UIKit.
    val name = if (Platform.osFamily == OsFamily.MACOSX) "macOS" else "iPhone; iOS"
    return NSProcessInfo.processInfo.operatingSystemVersion.useContents {
        "$name $majorVersion.$minorVersion"
    }
}
