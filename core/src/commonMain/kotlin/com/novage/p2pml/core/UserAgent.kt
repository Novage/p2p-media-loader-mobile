package com.novage.p2pml.core

/**
 * The library's `navigator.userAgent`, such as `P2PMediaLoaderNative/0.1.0 (Android 12)`. The core
 * reads it for its own default of the segment memory limit, which the library's replaces
 * ([defaultMemoryLimit]), and its logger adds `%c` colour codes for "AppleWebKit/" or "Firefox/",
 * which this value does not have. See specs/engine.md, "Globals".
 */
internal fun libraryUserAgent(system: String = systemName()): String =
    "P2PMediaLoaderNative/${P2pMediaLoader.version} ($system)"

/** The system and its version, such as "Android 12". */
internal expect fun systemName(): String
