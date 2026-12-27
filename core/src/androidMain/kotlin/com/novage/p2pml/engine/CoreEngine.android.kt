package com.novage.p2pml.engine

internal actual fun <T : Any> nativeOrNull(create: () -> T): T? =
    try {
        create()
    } catch (_: LinkageError) {
        null
    }
