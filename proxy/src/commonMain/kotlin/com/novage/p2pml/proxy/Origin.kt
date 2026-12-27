package com.novage.p2pml.proxy

import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.HttpRequestSetupContext
import com.novage.p2pml.core.RequestByteRange
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.util.flattenEntries
import io.ktor.utils.io.readAvailable

/**
 * The server's requests to the origins (specs/local-server.md, "Requests to the origin"), with
 * [client], which does not follow redirects, and with what the app's [setup] gives.
 */
internal class Origin(
    private val client: HttpClient,
    private val setup: () -> HttpRequestSetup?,
) {
    /**
     * Sends [request], with the player's headers except [dropped], and gives the response to
     * [answer], with the URL that it asked for.
     */
    suspend fun load(
        request: LocalRequest,
        dropped: Set<String> = emptySet(),
        answer: suspend (url: String, response: HttpResponse) -> Unit,
    ) {
        val url = request.url.toString()
        val own = setup()?.setUp(HttpRequestSetupContext(url, null, rangeOf(request.headers)))
        val sentUrl = own?.url ?: url
        client
            .prepareRequest(sentUrl) {
                method = request.method
                headers {
                    appendAll(request.headers.without(PLAYER_ONLY + dropped))
                    // Else the client asks for a compressed response, and gives it without its
                    // length.
                    if (
                        HttpHeaders.AcceptEncoding !in dropped &&
                            HttpHeaders.AcceptEncoding !in this
                    ) {
                        append(HttpHeaders.AcceptEncoding, "identity")
                    }
                    for ((name, value) in own?.headers.orEmpty()) set(name, value)
                    // Ktor fails a request that has it and no body.
                    remove(HttpHeaders.ContentType)
                }
            }
            .execute { answer(sentUrl, it) }
    }
}

/** The one byte range that a request with [headers] asks for, or null. */
internal fun rangeOf(headers: Headers): RequestByteRange? {
    val (start, end) =
        headers[HttpHeaders.Range]?.let(RANGE::matchEntire)?.destructured ?: return null
    return start.toLongOrNull()?.let { RequestByteRange(it, end.toLongOrNull()) }
}

/** The headers of the origin's response that fit a local port, except [dropped]. */
internal fun HttpResponse.headersForPlayer(
    dropped: Set<String> = emptySet()
): List<Pair<String, String>> = headers.without(ORIGIN_ONLY + dropped).flattenEntries()

/** Sends the origin's [response] to the player as it is. */
internal suspend fun LocalResponse.pass(response: HttpResponse) {
    send(response.status.value, response.headersForPlayer(), response.contentLength()) {
        response.writeTo(it)
    }
}

/** Writes the body of the origin's response as it comes. */
internal suspend fun HttpResponse.writeTo(body: BodyWriter) {
    val channel = bodyAsChannel()
    val buffer = ByteArray(CHUNK_BYTES)
    while (true) {
        val count = channel.readAvailable(buffer, 0, buffer.size)
        if (count < 0) break
        body.write(buffer, 0, count)
    }
    // The network cut the body off.
    channel.closedCause?.let { throw it }
}

// These headers except [names], the ones that belong to one connection, and the ones for web pages.
private fun Headers.without(names: Set<String>): Headers {
    val named = getAll(HttpHeaders.Connection).orEmpty().flatMap { it.split(',') }
    val omitted = CONNECTION_ONLY + names + named.map { it.trim() }
    return Headers.build {
        this@without.forEach { name, values ->
            val isOmitted =
                omitted.any { it.equals(name, ignoreCase = true) } ||
                    name.startsWith("Access-Control-", ignoreCase = true)
            if (!isOmitted) appendAll(name, values)
        }
    }
}

private val RANGE = Regex("bytes=(\\d+)-(\\d*)")

private const val CHUNK_BYTES = 64 * 1024

private val CONNECTION_ONLY =
    setOf(
        HttpHeaders.Connection,
        "Keep-Alive",
        "Proxy-Connection",
        HttpHeaders.ProxyAuthenticate,
        HttpHeaders.ProxyAuthorization,
        HttpHeaders.TE,
        HttpHeaders.Trailer,
        HttpHeaders.TransferEncoding,
        HttpHeaders.Upgrade,
        // The one who sends the message gives it.
        HttpHeaders.ContentLength,
    )

// The player has one local host for all origins: see "Cookies" in the spec.
private val PLAYER_ONLY = setOf(HttpHeaders.Host, HttpHeaders.Cookie)

// What an origin says to a browser of itself, and not of a local port.
private val ORIGIN_ONLY =
    setOf(HttpHeaders.SetCookie, "Set-Cookie2", "Alt-Svc", "Content-Security-Policy")
