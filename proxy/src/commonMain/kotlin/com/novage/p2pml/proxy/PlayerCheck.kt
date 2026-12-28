package com.novage.p2pml.proxy

import kotlin.uuid.Uuid

/**
 * How the local server knows the app's own player (specs/local-server.md, "Who can use the ports"):
 * by its connection, or by the credentials in each request. Any thread.
 */
internal fun interface PlayerCheck {
    /**
     * New credentials for a port, `name:password`, for the user part of its URLs: the port answers
     * only a request that has them. Null when the check of the connection is enough.
     */
    fun newCredentials(): String? = null

    /** Whether the player can have the client's end of this connection to [serverPort]. */
    fun isOwnConnection(serverPort: Int, clientAddress: ByteArray, clientPort: Int): Boolean
}

/** The check of this platform; null where the local server cannot run. */
internal expect fun newPlayerCheck(): PlayerCheck?

/** A secret in the user part of the local URL: the player sends it after a 401. */
internal class SecretCheck : PlayerCheck {
    // Its random numbers are fit for a secret, on each platform.
    override fun newCredentials() = "p2p:${Uuid.random().toHexString()}"

    // The player's connections can come from any process: only its requests show the secret.
    override fun isOwnConnection(serverPort: Int, clientAddress: ByteArray, clientPort: Int) = true
}
