package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher

/**
 * `Dispatchers.IO`, which common code does not see. A limited view of it has threads of its own,
 * beyond the ones that the app's use of it can take.
 */
internal expect val ioDispatcher: CoroutineDispatcher
