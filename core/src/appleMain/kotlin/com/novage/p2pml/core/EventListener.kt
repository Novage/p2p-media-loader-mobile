package com.novage.p2pml.core

/**
 * A listener of one event in Swift, for the `addEventListener(listener:)` of [Core] and of
 * `ProxyP2PEngine`: it calls its function with the details of each event, one at a time, on a
 * thread of the library. In Swift 6, write `@Sendable` at the function: one that belongs to the
 * main actor ends the app when it is called. Keep the listener to remove it later; its function
 * then needs `[weak self]`. Added twice, it is called twice.
 *
 * Swift has it in place of [CoreEventListener]: Kotlin's generic functions and interfaces lose
 * their type on the way to Swift, and a generic class keeps it.
 */
public class EventListener<T : Any>(
    private val event: CoreEvent<T>,
    onEvent: (details: T) -> Unit,
) : AnyEventListener() {
    private val listener = CoreEventListener(onEvent)

    override fun addTo(core: Core) {
        core.addEventListener(event, listener)
    }

    override fun removeFrom(core: Core) {
        core.removeEventListener(event, listener)
    }
}

/** An [EventListener] of any event. */
public abstract class AnyEventListener internal constructor() {
    internal abstract fun addTo(core: Core)

    internal abstract fun removeFrom(core: Core)
}

/** Calls [listener] with each event that it is for: see [Core.addEventListener]. */
public fun Core.addEventListener(listener: AnyEventListener) {
    listener.addTo(this)
}

/** Stops [listener]: see [Core.removeEventListener]. */
public fun Core.removeEventListener(listener: AnyEventListener) {
    listener.removeFrom(this)
}
