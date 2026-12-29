package com.novage.p2pml.proxy

import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.HttpRequestSetupContext
import com.novage.p2pml.core.RequestByteRange
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.HttpResponse
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.util.flattenEntries
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.toByteArray

/**
 * The server's requests to the origins (specs/local-server.md, "Requests to the origin"), with
 * [client], which does not follow redirects, and with what the app's [setup] gives.
 */
internal class Origin(
    private val client: HttpClient,
    private val setup: () -> HttpRequestSetup?,
) {
    /**
     * Sends [request], without the headers [dropped], and gives the response to [answer], with the
     * URL that it asked for. With [part], it asks for these bytes, and not for those of [request],
     * unless the app's function gives a range of its own.
     */
    suspend fun load(
        request: LocalRequest,
        dropped: Set<String> = emptySet(),
        part: RequestByteRange? = null,
        answer: suspend (url: String, response: HttpResponse) -> Unit,
    ) {
        val url = request.url.toString()
        val range = part ?: rangeOf(request.headers).takeUnless { HttpHeaders.Range in dropped }
        val own = setup()?.setUp(HttpRequestSetupContext(url, null, range))
        val sentUrl = own?.url ?: url
        client
            .prepareRequest(sentUrl) {
                method = request.method
                headers {
                    for ((name, value) in request.headers.without(PLAYER_ONLY)) append(name, value)
                    // Else the client asks for a compressed response, and gives it without its
                    // length.
                    if (HttpHeaders.AcceptEncoding !in this) {
                        append(HttpHeaders.AcceptEncoding, "identity")
                    }
                    part?.let { set(HttpHeaders.Range, "bytes=${it.start}-${it.end ?: ""}") }
                    for ((name, value) in own?.headers.orEmpty()) set(name, value)
                    // Ktor fails a request that has it and no body.
                    remove(HttpHeaders.ContentType)
                    // The app's too: its function does not know what the request is for.
                    for (name in dropped) {
                        if (part == null || name != HttpHeaders.Range) remove(name)
                    }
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
): List<Pair<String, String>> = headers.without(ORIGIN_ONLY + dropped)

/** Sends the origin's [response] to the player as it is, with its body from [channel]. */
internal suspend fun LocalResponse.pass(response: HttpResponse, channel: ByteReadChannel) {
    send(response.status.value, response.headersForPlayer(), response.contentLength()) {
        channel.writeTo(it)
    }
}

/**
 * The body of this response, from its [channel]. Fails when it is not whole: HTTP/2 can end one
 * early with no error.
 */
internal suspend fun HttpResponse.wholeBody(channel: ByteReadChannel): ByteArray {
    val bytes = channel.toByteArray()
    val size = bytes.size.toLong()
    val length = contentLength() ?: size
    check(size == length) { "The body had $size bytes of $length" }
    return bytes
}

/** Writes the body of an origin's response as it comes, and gives its size. */
internal suspend fun ByteReadChannel.writeTo(body: BodyWriter): Long {
    val buffer = ByteArray(CHUNK_BYTES)
    var size = 0L
    while (true) {
        val count = readAvailable(buffer, 0, buffer.size)
        if (count < 0) break
        body.write(buffer, 0, count)
        size += count
    }
    // The network cut the body off.
    closedCause?.let { throw it }
    return size
}

// These headers except [names], the ones that belong to one connection, and the ones for web pages.
// Pairs, and not Headers: those refuse a name that is not correct, and an origin can send one.
private fun Headers.without(names: Set<String>): List<Pair<String, String>> {
    val named = getAll(HttpHeaders.Connection).orEmpty().flatMap { it.split(',') }
    val omitted = CONNECTION_ONLY + names + named.map { it.trim() }
    return flattenEntries().filter { (name) ->
        omitted.none { it.equals(name, ignoreCase = true) } &&
            !name.startsWith("Access-Control-", ignoreCase = true)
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

// What asks for a part of a body, for a compressed one, or for none when it did not change.
internal val WHOLE_BODY =
    setOf(
        HttpHeaders.AcceptEncoding,
        HttpHeaders.Range,
        HttpHeaders.IfRange,
        HttpHeaders.IfNoneMatch,
        HttpHeaders.IfModifiedSince,
    )
