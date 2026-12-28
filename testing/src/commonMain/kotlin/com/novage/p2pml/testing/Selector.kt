package com.novage.p2pml.testing

import io.ktor.network.selector.SelectorManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The selector of a test's sockets. On the JVM it blocks its thread, and by default that is one of
 * `Dispatchers.Default`: a computer with few cores then has none left for the test.
 */
internal fun newSelector() = SelectorManager(@Suppress("InjectDispatcher") Dispatchers.IO)
