@file:OptIn(ExperimentalObjCRefinement::class)

package com.novage.p2pml.internal

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HidesFromObjC

/**
 * What the library's modules share and an app does not use: it can change or go in any version. It
 * is public only because Kotlin's `internal` ends at a module. Swift does not see it.
 */
@RequiresOptIn("This is internal to P2P Media Loader Mobile and can change in any version.")
@HidesFromObjC
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class InternalP2pmlApi
