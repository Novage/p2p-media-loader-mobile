package com.novage.p2pml.internal

import com.novage.p2pml.engine.NativeEngine
import com.novage.p2pml.engine.nativeOrNull

/** The process of the connection; null without the library's native code (on 32-bit x86). */
@InternalP2pmlApi
public actual fun newConnectionCheck(): ConnectionCheck? = nativeOrNull {
    // Loads the library: no connection has port 0.
    NativeEngine.isOwnConnection(0, 0)
    ConnectionCheck { serverPort, clientAddress, clientPort ->
        // Another app can have the port of the player at another address, such as 127.0.0.2.
        clientAddress.contentEquals(LOOPBACK) &&
            NativeEngine.isOwnConnection(serverPort, clientPort)
    }
}

private val LOOPBACK = byteArrayOf(127, 0, 0, 1)
