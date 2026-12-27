package com.novage.p2pml.internal

/**
 * What the library's modules share and an app does not use: it can change or go in any version. It
 * is public only because Kotlin's `internal` ends at a module.
 */
@RequiresOptIn("This is internal to P2P Media Loader Mobile and can change in any version.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class InternalP2pmlApi
