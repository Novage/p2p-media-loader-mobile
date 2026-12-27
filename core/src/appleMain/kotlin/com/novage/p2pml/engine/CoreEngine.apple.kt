package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent

internal actual fun newCoreEngine(): CoreEngine? = JsEngine(libraryUserAgent())

// The native code is in the library itself.
internal actual fun <T : Any> nativeOrNull(create: () -> T): T? = create()
