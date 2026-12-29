package com.novage.p2pml.proxy

import com.novage.p2pml.core.AnyEventListener
import com.novage.p2pml.core.addEventListener
import com.novage.p2pml.core.removeEventListener

/**
 * Calls [listener] for each of its events, for all streams of the engine, until
 * `removeEventListener` or `close`.
 */
public fun ProxyP2PEngine.addEventListener(listener: AnyEventListener) {
    core.addEventListener(listener)
}

/** Stops [listener]. It can still get an event that is on its way. */
public fun ProxyP2PEngine.removeEventListener(listener: AnyEventListener) {
    core.removeEventListener(listener)
}
