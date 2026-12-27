package com.novage.p2pml.engine

// The engine does not run on iOS: see KNOWN-ISSUES.md.
internal actual fun newCoreEngine(): CoreEngine? = null

// The native code is in the library itself.
internal actual fun <T : Any> nativeOrNull(create: () -> T): T? = create()
