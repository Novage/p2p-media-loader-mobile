package com.novage.p2pml.engine

// The native code is in the library itself.
internal actual fun <T : Any> nativeOrNull(create: () -> T): T? = create()
