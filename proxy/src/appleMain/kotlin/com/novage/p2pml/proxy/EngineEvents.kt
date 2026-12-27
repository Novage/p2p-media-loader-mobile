package com.novage.p2pml.proxy

import com.novage.p2pml.core.AnyEventListener

/** Calls [listener] with each event that it is for: see [ProxyP2PEngine.addEventListener]. */
public fun ProxyP2PEngine.addEventListener(listener: AnyEventListener) {
    listener.addTo(core)
}

/** Stops [listener]: see [ProxyP2PEngine.removeEventListener]. */
public fun ProxyP2PEngine.removeEventListener(listener: AnyEventListener) {
    listener.removeFrom(core)
}
