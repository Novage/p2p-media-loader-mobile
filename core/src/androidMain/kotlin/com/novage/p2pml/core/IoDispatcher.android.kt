package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** A limited view has threads of its own, beyond the ones that the app's use of it can take. */
@Suppress("InjectDispatcher") // The one place that names it.
internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
