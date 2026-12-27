package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent

internal actual fun newCoreEngine(): CoreEngine? = nativeOrNull { JsEngine(libraryUserAgent()) }

/** What [create] gives, or null without the library's native code (on 32-bit x86). */
internal fun <T : Any> nativeOrNull(create: () -> T): T? =
    try {
        create()
    } catch (_: LinkageError) {
        null
    }
