package com.novage.p2pml.proxy

import com.novage.p2pml.internal.newConnectionCheck

/** The process of the connection: Android's HTTP clients do not send the user part of a URL. */
internal actual fun newPlayerCheck(): PlayerCheck? =
    newConnectionCheck()?.let { PlayerCheck(it::isOwn) }
