package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent

internal actual fun newCoreEngine(): CoreEngine? = nativeOrNull { JsEngine(libraryUserAgent()) }

internal actual fun <T : Any> nativeOrNull(create: () -> T): T? =
    try {
        create()
    } catch (_: LinkageError) {
        null
    }
