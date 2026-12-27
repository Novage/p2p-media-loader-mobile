package com.novage.p2pml.internal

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

/** The platform's check, or null when it has none: the local server then cannot run. */
@InternalP2pmlApi public expect fun newConnectionCheck(): ConnectionCheck?

/** A check of the address, then of the ports with [isOwnConnection], the C engine's (peer.h). */
@InternalP2pmlApi
internal fun loopbackCheck(
    isOwnConnection: (serverPort: Int, clientPort: Int) -> Boolean
): ConnectionCheck = ConnectionCheck { serverPort, clientAddress, clientPort ->
    // Another app can have the port of the player at another address, such as 127.0.0.2.
    clientAddress.contentEquals(LOOPBACK) && isOwnConnection(serverPort, clientPort)
}

private val LOOPBACK = byteArrayOf(127, 0, 0, 1)
