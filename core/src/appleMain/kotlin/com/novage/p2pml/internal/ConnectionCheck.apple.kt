package com.novage.p2pml.internal

import com.novage.p2pml.cinterop.p2pml_is_own_connection
import kotlinx.cinterop.ExperimentalForeignApi

/** The process of the connection. That it works on an iPhone is not checked (TODO.md). */
@OptIn(ExperimentalForeignApi::class)
@InternalP2pmlApi
public actual fun newConnectionCheck(): ConnectionCheck? =
    ConnectionCheck { serverPort, clientAddress, clientPort ->
        // Another app can have the port of the player at another address, such as 127.0.0.2.
        clientAddress.contentEquals(LOOPBACK) &&
            p2pml_is_own_connection(serverPort.toUShort(), clientPort.toUShort())
    }

private val LOOPBACK = byteArrayOf(127, 0, 0, 1)
