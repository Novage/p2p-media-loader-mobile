package com.novage.p2pml.core

/**
 * A listener of one event, for Swift:
 * ```swift
 * let listener = EventListener(event: CoreEventOnChunkDownloaded.shared) { @Sendable chunk in
 *     print(chunk.downloadSource, chunk.bytesLength)
 * }
 * engine.addEventListener(listener: listener)
 * ```
 *
 * The library calls the function on a thread of its own, one event at a time. **In Swift 6, write
 * `@Sendable`:** without it, the function can belong to the main actor, and the app ends at the
 * first event. To change the UI, start a `Task { @MainActor in ... }` in it.
 *
 * Until the engine closes, it holds the function and everything that the function uses. Write
 * `[weak self]` when the function uses the owner of the engine.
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
