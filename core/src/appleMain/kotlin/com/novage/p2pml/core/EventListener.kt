package com.novage.p2pml.core

import com.novage.p2pml.internal.InternalP2pmlApi

/**
 * A listener of one event in Swift, for the `addEventListener(listener:)` of [Core] and of
 * `ProxyP2PEngine`: it calls its function with the details of each event, one at a time, on a
 * thread of the library. Keep it to remove it later. Added twice, it is called twice.
 *
 * Swift has it in place of [CoreEventListener]: Kotlin's generic functions and interfaces lose
 * their type on the way to Swift, and a generic class keeps it.
 */
public class EventListener<T : Any>(
    private val event: CoreEvent<T>,
    onEvent: (details: T) -> Unit,
) : AnyEventListener() {
    private val listener = CoreEventListener<T> { onEvent(it) }

    @InternalP2pmlApi
    override fun addTo(core: Core) {
        core.addEventListener(event, listener)
    }

    @InternalP2pmlApi
    override fun removeFrom(core: Core) {
        core.removeEventListener(event, listener)
    }
}

/** An [EventListener] of any event. */
public abstract class AnyEventListener internal constructor() {
    @InternalP2pmlApi public abstract fun addTo(core: Core)

    @InternalP2pmlApi public abstract fun removeFrom(core: Core)
}

/** Calls [listener] with each event that it is for: see [Core.addEventListener]. */
@OptIn(InternalP2pmlApi::class)
public fun Core.addEventListener(listener: AnyEventListener) {
    listener.addTo(this)
}

/** Stops [listener]: see [Core.removeEventListener]. */
@OptIn(InternalP2pmlApi::class)
public fun Core.removeEventListener(listener: AnyEventListener) {
    listener.removeFrom(this)
}
