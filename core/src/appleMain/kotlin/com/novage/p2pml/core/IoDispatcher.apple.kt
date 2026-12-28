package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The system's own queue, which starts more threads when tasks block. Not `Dispatchers.IO`: on
 * Apple platforms, each of its threads wakes 10 to 20 times a second for as long as the app runs,
 * also with nothing to do.
 */
@Suppress("InjectDispatcher") // The one place that names it.
internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.Default
