package com.novage.p2pml.core

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.Foundation.NSProcessInfo

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
internal actual fun systemName(): String {
    val name =
        when (Platform.osFamily) {
            OsFamily.MACOSX -> "macOS"
            OsFamily.TVOS -> "tvOS"
            // On an iPad too: its name needs UIKit.
            else -> "iPhone; iOS"
        }
    return NSProcessInfo.processInfo.operatingSystemVersion.useContents {
        "$name $majorVersion.$minorVersion"
    }
}
