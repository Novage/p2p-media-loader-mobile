package com.novage.p2pml.proxy

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * How the local server knows the app's own player (specs/local-server.md, "Who can use the ports"):
 * by its connection, or else by the credentials in each request. Any thread.
 */
internal fun interface PlayerCheck {
    /**
     * New credentials for a port, `name:password`, for the user part of its URLs: a connection that
     * is not of this process must show them in each request. Null when the server closes it.
     */
    fun newCredentials(): String? = null

    /** Whether this process has the client's end of this connection to [serverPort]. */
    fun isOwnConnection(serverPort: Int, clientAddress: ByteArray, clientPort: Int): Boolean
}

/** The check of this platform; null where the local server cannot run. */
internal expect fun newPlayerCheck(): PlayerCheck?

/**
 * A secret in the user part of the local URL, for the connections that are not [own]: the player
 * sends it after a 401.
 */
internal class SecretCheck(own: PlayerCheck) : PlayerCheck by own {
    // Its random numbers are fit for a secret, on each platform.
    @OptIn(ExperimentalUuidApi::class) // Until Kotlin 2.4.
    override fun newCredentials() = "p2p:${Uuid.random().toHexString()}"
}
