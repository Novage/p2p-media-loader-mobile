package com.novage.p2pml.core

import platform.Foundation.NSProcessInfo

internal actual fun deviceMemoryBytes(): Long = NSProcessInfo.processInfo.physicalMemory.toLong()
