package com.novage.p2pml.proxy

import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

internal const val TIMEOUT_MS = 10_000

/** A response as the player gets it. */
internal class Got(
    val status: Int,
    val headers: Map<String?, List<String>>,
    val body: ByteArray,
) {
    val text
        get() = body.decodeToString()

    operator fun get(name: String) =
        headers.entries.find { it.key.equals(name, ignoreCase = true) }?.value?.single()
}

/** Requests [url] as a player: with no redirect followed, unless the test follows it. */
internal fun get(
    url: String,
    headers: Map<String, String> = emptyMap(),
    method: String = "GET",
): Got {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.instanceFollowRedirects = false
    connection.requestMethod = method
    connection.readTimeout = TIMEOUT_MS
    headers.forEach(connection::setRequestProperty)
    val status = connection.responseCode
    val body =
        (if (status >= HttpURLConnection.HTTP_BAD_REQUEST) connection.errorStream
            else connection.inputStream)
            ?.readBytes()
    return Got(status, connection.headerFields, body ?: ByteArray(0))
}

/** Waits until nobody listens on [port]: the system closes a port a moment later. */
internal fun awaitClosed(port: Int) {
    val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS.toLong())
    while (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) {
        assertTrue(System.nanoTime() < end, "The port is still open")
    }
}
