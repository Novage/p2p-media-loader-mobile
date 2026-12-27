package com.novage.p2pml.proxy

/** Android closes no sockets of an app in the background. */
internal actual fun onAppReturn(action: () -> Unit): AutoCloseable = AutoCloseable {}
