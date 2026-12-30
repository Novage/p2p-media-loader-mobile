package com.novage.p2pml.core

/** Facts about the library. */
public object P2pMediaLoader {
    /** The version of the library, such as `1.0.0`. */
    // Not `const`: a constant is copied into each app that compiles against it.
    @Suppress("MayBeConstant") public val version: String = LIBRARY_VERSION
}
