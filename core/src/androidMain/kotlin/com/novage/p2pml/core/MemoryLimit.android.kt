package com.novage.p2pml.core

import android.system.Os
import android.system.OsConstants

// ActivityManager has the same number, but needs a Context.
internal actual fun deviceMemoryBytes(): Long =
    Os.sysconf(OsConstants._SC_PHYS_PAGES) * Os.sysconf(OsConstants._SC_PAGESIZE)
