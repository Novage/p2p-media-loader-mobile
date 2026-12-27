package com.novage.p2pml.proxy

/**
 * Whether the app's players reach 127.0.0.1. A proxy in the settings of the network can take these
 * requests too, and nothing would play.
 */
internal expect fun isLocalhostReachable(): Boolean
