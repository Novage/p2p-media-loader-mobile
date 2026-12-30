package com.novage.p2pml.core

// A class in Swift can implement Kotlin's interfaces, but it cannot throw through them. So a
// function of the app that can fail gives its error as a text, and Kotlin throws it.

/** What a function in Swift gave: [value], or [error] when it threw. */
public class SwiftResult(internal val value: Any?, internal val error: String?)

/** An [HttpRequestSetup] of a function that gives an [HttpRequest] or null. */
public fun httpRequestSetup(function: (HttpRequestSetupContext) -> SwiftResult): HttpRequestSetup =
    HttpRequestSetup {
        function(it).get() as HttpRequest?
    }

/** A [P2PSegmentValidator] of a function that gives a `Boolean`. */
public fun p2pSegmentValidator(function: (P2PSegmentContext) -> SwiftResult): P2PSegmentValidator =
    P2PSegmentValidator {
        function(it).get() as Boolean
    }

private fun SwiftResult.get(): Any? {
    check(error == null) { error.orEmpty() }
    return value
}
