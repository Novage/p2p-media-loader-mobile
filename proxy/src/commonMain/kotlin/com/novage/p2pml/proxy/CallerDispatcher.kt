package com.novage.p2pml.proxy

import kotlinx.coroutines.CoroutineDispatcher

/**
 * A dispatcher to the thread that calls this, through its event loop.
 *
 * @throws IllegalStateException when the thread has none.
 */
internal expect fun callerDispatcher(): CoroutineDispatcher
