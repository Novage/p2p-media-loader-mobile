package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Suppress("InjectDispatcher") // The one place that names it.
internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
