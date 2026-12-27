package com.novage.p2pml.proxy

import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

/** Java's HTTP clients ask this selector. With an empty bypass list, it has no localhost rule. */
internal actual fun isLocalhostReachable(): Boolean =
    ProxySelector.getDefault()?.select(URI("http://127.0.0.1/"))?.firstOrNull().let {
        it == null || it.type() == Proxy.Type.DIRECT
    }
