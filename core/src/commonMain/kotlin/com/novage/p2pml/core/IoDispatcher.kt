package com.novage.p2pml.core

import kotlinx.coroutines.CoroutineDispatcher

/**
 * The dispatcher of the library's background work, whose tasks can block. Each user takes a limited
 * view of it, so that its own tasks do not take the threads of the others.
 */
internal expect val ioDispatcher: CoroutineDispatcher
