package com.novage.p2pml.proxy

import com.novage.p2pml.core.AnyEventListener
import com.novage.p2pml.core.addEventListener
import com.novage.p2pml.core.removeEventListener

/** Calls [listener] with each event that it is for: see [ProxyP2PEngine.addEventListener]. */
public fun ProxyP2PEngine.addEventListener(listener: AnyEventListener) {
    core.addEventListener(listener)
}

/** Stops [listener]: see [ProxyP2PEngine.removeEventListener]. */
public fun ProxyP2PEngine.removeEventListener(listener: AnyEventListener) {
    core.removeEventListener(listener)
}
