package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The dispatcher of the library's background work. A limited view of it has threads of its own,
 * beyond the ones that the app's use of `Dispatchers.IO` can take.
 */
@Suppress("InjectDispatcher") // The one place that names it.
internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
