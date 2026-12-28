package com.novage.p2pml.proxy

import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * How the local server knows the app's own player (specs/local-server.md, "Who can use the ports"):
 * by its connection, or by each request. Any thread.
 */
internal interface PlayerCheck {
    /** What stands before the host in each local URL: empty, or with an `@` at its end. */
    val userPart: String
        get() = ""

    /** Whether the player can have the client's end of this connection to [serverPort]. */
    fun isOwnConnection(serverPort: Int, clientAddress: ByteArray, clientPort: Int): Boolean = true

    /** Whether a request with this `Authorization` header is one of the player. */
    fun isOwnRequest(authorization: String?): Boolean = true
}

/** The check of this platform; null where the local server cannot run. */
internal expect fun newPlayerCheck(): PlayerCheck?

/** A secret in the user part of the local URL: the player sends it after a 401. */
@OptIn(ExperimentalUuidApi::class)
internal class SecretCheck : PlayerCheck {
    // Its random numbers are fit for a secret, on each platform.
    private val credentials = "p2p:${Uuid.random().toHexString()}"
    private val expected = "Basic ${Base64.encode(credentials.encodeToByteArray())}"

    override val userPart = "$credentials@"

    override fun isOwnRequest(authorization: String?) = authorization == expected
}
