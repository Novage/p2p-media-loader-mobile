package com.novage.p2pml.proxy

/**
 * Calls [action] each time the app comes back from the background, until the result is closed: iOS
 * can close the listening sockets of an app that it suspends. On other platforms it never comes.
 */
internal expect fun onAppReturn(action: () -> Unit): AutoCloseable
