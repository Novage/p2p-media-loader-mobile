package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent

internal actual fun newCoreEngine(): CoreEngine? = engineOrNull { JsEngine(libraryUserAgent()) }

/** [newEngine]'s engine, or null without the library's native code (on 32-bit x86). */
internal fun engineOrNull(newEngine: () -> CoreEngine): CoreEngine? =
    try {
        newEngine()
    } catch (_: LinkageError) {
        null
    }
