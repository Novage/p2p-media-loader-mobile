package com.novage.p2pml.internal

import com.novage.p2pml.engine.NativeEngine
import com.novage.p2pml.engine.nativeOrNull

/**
 * Says who is at the other end of a connection to the local server (specs/local-server.md, "Who can
 * use the ports").
 */
@InternalP2pmlApi
public fun interface ConnectionCheck {
    /**
     * Whether this process has the client's end of the connection from [clientAddress] and
     * [clientPort] to [serverPort] of 127.0.0.1. False once the client closed it. Any thread.
     */
    public fun isOwn(serverPort: Int, clientAddress: ByteArray, clientPort: Int): Boolean
}

/**
 * The process of the connection; null without the library's native code (on 32-bit x86): the local
 * server then cannot run. That it works on an iPhone is not checked (TODO.md).
 */
@InternalP2pmlApi
public fun newConnectionCheck(): ConnectionCheck? = nativeOrNull {
    // Loads the library: no connection has port 0.
    NativeEngine.isOwnConnection(0, 0)
    ConnectionCheck { serverPort, clientAddress, clientPort ->
        // Another app can have the port of the player at another address, such as 127.0.0.2.
        clientAddress.contentEquals(LOOPBACK) &&
            NativeEngine.isOwnConnection(serverPort, clientPort)
    }
}

private val LOOPBACK = byteArrayOf(127, 0, 0, 1)
