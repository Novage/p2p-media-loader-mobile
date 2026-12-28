package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher

/**
 * The dispatcher of the library's background work, whose tasks can block. Use only a limited view
 * of it: a view has threads of its own, which neither the app nor another view can take.
 */
internal expect val ioDispatcher: CoroutineDispatcher
