package com.novage.p2pml.core

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The listeners of a [Core]'s events, and where they run. [subscribe] tells the bridge to forward
 * an event (true) or to stop (false): at the first listener of the event, and after the last. The
 * listeners run one at a time, in order, on a background thread and never on the engine thread, so
 * that they can call the core and take their time; [warn] reports a listener that throws.
 */
internal class EventHub(
    private val subscribe: (name: String, listen: Boolean) -> Unit,
    private val warn: (String) -> Unit,
) {
    // An event and its listeners: a new list at each change, so that a delivery keeps its own.
    private class Listeners(val event: CoreEvent<*>, val all: List<CoreEventListener<*>>)

    // Guards the listeners, and their count against subscribe.
    private val lock = SynchronizedObject()
    // By the event's JS name.
    private val listeners = HashMap<String, Listeners>()
    // One event at a time: the order stays, as no delivery suspends.
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(1))

    fun <T> add(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        synchronized(lock) {
            if (!scope.isActive) return
            val all = listeners[event.name]?.all.orEmpty()
            listeners[event.name] = Listeners(event, all + listener)
            if (all.isEmpty()) subscribe(event.name, true)
        }
    }

    fun <T> remove(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        synchronized(lock) {
            val all = listeners[event.name]?.all.orEmpty()
            // The first of equal ones, as List.minus.
            val left = all - listener
            if (left.size == all.size) return
            if (left.isEmpty()) listeners.remove(event.name)
            else listeners[event.name] = Listeners(event, left)
            if (left.isEmpty()) subscribe(event.name, false)
        }
    }

    /** Event [name] with its [json] details, from the engine thread: delivered later, in order. */
    fun post(name: String, json: String) {
        scope.launch { deliver(name, json) }
    }

    // To each listener of the event at this moment.
    private fun deliver(name: String, json: String) {
        val list = synchronized(lock) { listeners[name] } ?: return
        val details = detailsOf(list.event, json) ?: return
        for (listener in list.all) {
            try {
                // Safe: a list holds only listeners of its event, whose parse gives their type.
                @Suppress("UNCHECKED_CAST") (listener as CoreEventListener<Any?>).onEvent(details)
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                // As the JS core, which swallows any throw: one listener's failure does not stop
                // the others, and does not end the app.
                // The text of an app's exception can throw too: then its class.
                val text = runCatching { e.stackTraceToString() }.getOrElse { _ -> e.className() }
                warn("A listener of $name threw: $text")
            }
        }
    }

    private fun detailsOf(event: CoreEvent<*>, json: String): Any? =
        try {
            event.detailsOf(json)
        } catch (e: IllegalArgumentException) {
            warn("The details of ${event.name} could not be read: $e")
            null
        }

    /**
     * Drops the events whose delivery has not started, and the listeners: one in Swift can hold the
     * core's owner, and Kotlin's garbage collector does not see such a cycle. A listener that runs
     * ends as usual.
     */
    fun close() {
        scope.cancel()
        synchronized(lock) { listeners.clear() }
    }
}
