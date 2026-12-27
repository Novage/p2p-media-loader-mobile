package com.novage.p2pml.core

/**
 * The library's `navigator.userAgent`, such as `P2PMediaLoaderMobile/0.1.0 (Android 12)`. The core
 * reads it for its default segment memory limit ("Android" without "Chrome", and "iPhone": 1024
 * MiB), and its logger adds `%c` colour codes for "AppleWebKit/" or "Firefox/", which this value
 * does not have. See specs/engine.md, "Globals".
 */
internal fun libraryUserAgent(system: String = systemName()): String =
    "P2PMediaLoaderMobile/${P2pMediaLoader.version} ($system)"

/** The system and its version, such as "Android 12". */
internal expect fun systemName(): String
