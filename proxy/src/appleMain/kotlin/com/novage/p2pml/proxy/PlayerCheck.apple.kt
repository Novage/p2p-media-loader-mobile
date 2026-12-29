package com.novage.p2pml.proxy

import com.novage.p2pml.internal.newConnectionCheck

/**
 * The process of the connection, or a secret: on an iPhone, a process of the system opens
 * AVPlayer's connections, and other players open their own.
 */
internal actual fun newPlayerCheck(): PlayerCheck? =
    newConnectionCheck()?.let { SecretCheck(it::isOwn) }
