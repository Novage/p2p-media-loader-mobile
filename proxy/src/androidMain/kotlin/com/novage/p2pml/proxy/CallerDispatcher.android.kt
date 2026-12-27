package com.novage.p2pml.proxy

import android.os.Handler
import android.os.Looper
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable

/** Android's event loop is the thread's [Looper]. */
internal actual fun callerDispatcher(): CoroutineDispatcher {
    val looper = checkNotNull(Looper.myLooper()) { "openStream needs a thread with a Looper" }
    val handler = Handler(looper)
    return object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handler.post(block)
        }
    }
}
