package com.novage.p2pml.internal

import com.novage.p2pml.cinterop.p2pml_is_own_connection
import kotlinx.cinterop.ExperimentalForeignApi

/** The process of the connection. That it works on an iPhone is not checked (TODO.md). */
@OptIn(ExperimentalForeignApi::class)
@InternalP2pmlApi
public actual fun newConnectionCheck(): ConnectionCheck? = loopbackCheck { serverPort, clientPort ->
    p2pml_is_own_connection(serverPort.toUShort(), clientPort.toUShort())
}
