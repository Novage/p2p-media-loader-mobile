package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// The one place that names it.
@Suppress("InjectDispatcher") internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
