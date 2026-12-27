package com.novage.p2pml.proxy

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.Foundation.NSThread

/** The main thread only: it is where an app uses its player, as AVPlayer asks for. */
internal actual fun callerDispatcher(): CoroutineDispatcher {
    check(NSThread.isMainThread) { "openStream needs the main thread" }
    return Dispatchers.Main
}
