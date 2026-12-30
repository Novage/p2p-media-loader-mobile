package com.novage.p2pml.core

/**
 * A listener of one event, for the layer in Swift: generic functions and interfaces lose their type
 * on the way to Swift, and generic classes keep it.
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

/**
 * Calls [listener] for each of its events, until `removeEventListener` or `close`. A listener that
 * is added twice is called twice.
 */
public fun Core.addEventListener(listener: AnyEventListener) {
    listener.addTo(this)
}

/** Stops [listener]. It can still get an event that is on its way. */
public fun Core.removeEventListener(listener: AnyEventListener) {
    listener.removeFrom(this)
}
